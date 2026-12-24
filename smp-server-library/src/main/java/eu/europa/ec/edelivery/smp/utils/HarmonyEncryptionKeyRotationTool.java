package eu.europa.ec.edelivery.smp.utils;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyFileWriter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static eu.europa.ec.edelivery.smp.utils.HarmonyOfflineConfigStore.DATABASE_URL_OPTION;
import static eu.europa.ec.edelivery.smp.utils.HarmonyOfflineConfigStore.DATABASE_USER_OPTION;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;

/**
 * Offline rotation of the configuration-encryption key, with every service and writer stopped.
 * The side key is persisted before any row changes and published only after their transaction
 * commits. A resumed run reuses it and skips ciphertext already under it. Cleartext marker rows
 * are independent of the key and remain unchanged.
 *
 * <p>The resolved environment and the configuration rows select the same key filename as the
 * application. The database password arrives only through the environment or its file companion.
 * Native SecurityUtils owns the key format and cipher. Plain JDBC leaves historical audit
 * ciphertext under its original key, which backups must retain.
 *
 * <p>Standard output carries the row report and the logger carries diagnostics.
 */
public final class HarmonyEncryptionKeyRotationTool {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyEncryptionKeyRotationTool.class);
    static final int EXIT_OK = 0;
    static final int EXIT_ERROR = 1;
    private static final String SECURITY_DIR_VARIABLE = "HARMONY_SECURITY_DIR";
    private static final Set<String> VALUE_OPTIONS = Set.of(DATABASE_URL_OPTION, DATABASE_USER_OPTION);

    private HarmonyEncryptionKeyRotationTool() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String... args) {
        try {
            HarmonyCommandLine commandLine = HarmonyCommandLine.parse(args, VALUE_OPTIONS, Set.of());
            HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(System.getenv());
            String url = commandLine.value(DATABASE_URL_OPTION);
            String user = commandLine.value(DATABASE_USER_OPTION);
            if (url == null || user == null) {
                throw new IllegalArgumentException(
                        "Usage: HarmonyEncryptionKeyRotationTool --db-url <url> --db-user <user>");
            }
            String password = HarmonyOfflineConfigStore.readPassword();
            String securityDirectory = System.getenv(SECURITY_DIR_VARIABLE);
            if (securityDirectory == null || securityDirectory.isBlank()) {
                throw new IllegalArgumentException("The environment variable " + SECURITY_DIR_VARIABLE
                        + " must name the directory holding the live encryption key.");
            }

            int rekeyed;
            Path liveKeyFile;
            Path sideFile;
            try (Connection connection = HarmonyOfflineConfigStore.open(commandLine, password)) {
                liveKeyFile = new File(securityDirectory, readEncryptionKeyFilename(connection, provenance)).toPath();
                if (!Files.exists(liveKeyFile)) {
                    throw new IllegalStateException("No encryption key exists at [" + liveKeyFile
                            + "]: the selected key file is missing. Restore the security directory from a backup"
                            + " before rotating.");
                }
                SecurityUtils.Secret oldSecret = SecurityUtils.readSecret(liveKeyFile.toFile());
                sideFile = HarmonySecurityMaterialProvisioner.rotationSideFile(liveKeyFile.toFile()).toPath();
                rekeyed = rekeyRows(connection, oldSecret, sideFile);
            }
            swapNewKeyLive(sideFile, liveKeyFile);
            System.out.println("Harmony encryption key rotation complete: re-encrypted " + rekeyed
                    + " row(s). The new key is live at [" + liveKeyFile + "].");
            return EXIT_OK;
        } catch (SQLException | IOException | RuntimeException rotationFailure) {
            LOG.error("Harmony encryption key rotation failed: [{}]", rotationFailure.getMessage());
            return EXIT_ERROR;
        }
    }

    static String readEncryptionKeyFilename(Connection connection, HarmonyProvenance provenance) throws SQLException {
        Properties databaseRows = new Properties();
        for (Map.Entry<String, String> row : HarmonyOfflineConfigStore.readRows(connection).entrySet()) {
            if (row.getValue() != null) {
                databaseRows.setProperty(row.getKey(), row.getValue());
            }
        }
        return HarmonyConfigurationResolver.effectiveRawValue(ENCRYPTION_FILENAME, databaseRows,
                provenance, ENCRYPTION_FILENAME.getDefValue());
    }

    /** Reuse the persisted key that may already protect committed rows after an interruption. */
    static SecurityUtils.Secret settleNewKey(Path sideFile) throws IOException {
        if (Files.exists(sideFile)) {
            LOG.info("Resuming an interrupted rotation with the key at [{}].", sideFile);
            return SecurityUtils.readSecret(sideFile.toFile());
        }
        HarmonyFileWriter.writeAtomically(sideFile,
                temp -> SecurityUtils.generatePrivateSymmetricKey(temp.toFile(), true),
                HarmonyFileWriter.OWNER_ONLY);
        return SecurityUtils.readSecret(sideFile.toFile());
    }

    /** Publication follows the row commit and consumes the pending-rotation mark. */
    static void swapNewKeyLive(Path sideFile, Path liveKeyFile) throws IOException {
        Files.move(sideFile, liveKeyFile, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * Select ciphertext and prove the live key reads it before settling a new side key.
     * Compute every rewrite before writing the rows together in one transaction.
     */
    static int rekeyRows(Connection connection, SecurityUtils.Secret oldSecret,
                         Path sideFile) throws SQLException, IOException {
        Set<String> encryptedProperties = new HashSet<>();
        for (SMPPropertyEnum property : SMPPropertyEnum.values()) {
            if (property.isEncrypted()) {
                encryptedProperties.add(property.getProperty());
            }
        }
        List<Row> selected = new ArrayList<>();
        for (Map.Entry<String, String> row : HarmonyOfflineConfigStore.readRows(connection).entrySet()) {
            if (!encryptedProperties.contains(row.getKey())) {
                continue;
            }
            String trimmed = row.getValue() == null ? "" : row.getValue().trim();
            if (!trimmed.isEmpty() && !SecurityUtils.isNonEncryptedValue(trimmed)) {
                selected.add(new Row(row.getKey(), trimmed));
            }
        }

        if (!Files.exists(sideFile)) {
            for (Row row : selected) {
                proveLiveKeyReads(row, oldSecret);
            }
        }
        SecurityUtils.Secret newSecret = settleNewKey(sideFile);
        List<Row> rewrites = new ArrayList<>();
        for (Row row : selected) {
            String rewritten = rewriteUnderRotationKey(row, oldSecret, newSecret);
            if (rewritten != null) {
                rewrites.add(new Row(row.name(), rewritten));
            }
        }

        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE SMP_CONFIGURATION SET PROPERTY_VALUE = ? WHERE PROPERTY_NAME = ?")) {
            for (Row row : rewrites) {
                update.setString(1, row.value());
                update.setString(2, row.name());
                update.executeUpdate();
                System.out.println("  rekey [" + row.name() + "].");
            }
            connection.commit();
        } catch (SQLException | RuntimeException rekeyFailure) {
            connection.rollback();
            throw rekeyFailure;
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
        return rewrites.size();
    }

    private static String decryptWithLiveKey(Row row, SecurityUtils.Secret oldSecret) {
        try {
            return SecurityUtils.decryptBase64ToString(oldSecret, row.value());
        } catch (RuntimeException notUnderOldKey) {
            return null;
        }
    }

    private static void proveLiveKeyReads(Row row, SecurityUtils.Secret oldSecret) {
        if (decryptWithLiveKey(row, oldSecret) == null) {
            throw new IllegalStateException("Row [" + row.name()
                    + "] does not decrypt under the live key. No rotation key was created.");
        }
    }

    private static String rewriteUnderRotationKey(Row row, SecurityUtils.Secret oldSecret,
                                                  SecurityUtils.Secret newSecret) {
        String cleartext = decryptWithLiveKey(row, oldSecret);
        if (cleartext != null) {
            return SecurityUtils.encryptStringToBase64(newSecret, cleartext);
        }
        // A resumed run may have committed this row before publishing the side key.
        try {
            SecurityUtils.decryptBase64ToString(newSecret, row.value());
            return null;
        } catch (RuntimeException notUnderNewKey) {
            throw new IllegalStateException("Row [" + row.name() + "] decrypts under neither the live key nor "
                    + "the rotation key. Restore the matching key file and re-run.");
        }
    }

    private record Row(String name, String value) {
    }
}
