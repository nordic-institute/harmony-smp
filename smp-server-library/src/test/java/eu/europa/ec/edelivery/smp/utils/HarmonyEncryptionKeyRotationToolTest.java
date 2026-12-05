package eu.europa.ec.edelivery.smp.utils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentNames;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.testutil.EnvironmentAssumptions.assumeUnset;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class HarmonyEncryptionKeyRotationToolTest {

    private static final String URL = "jdbc:h2:mem:harmonySmpKeyRotationToolTest;DB_CLOSE_DELAY=-1";

    @TempDir
    Path tempDir;

    private Connection connection;
    private Path sideFile;
    private SecurityUtils.Secret liveSecret;
    private SecurityUtils.Secret newSecret;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(URL);
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE SMP_CONFIGURATION ("
                    + "PROPERTY_NAME VARCHAR(512) PRIMARY KEY, PROPERTY_VALUE VARCHAR(4000))");
        }
        Path liveFile = tempDir.resolve("encryptionPrivateKey.private");
        SecurityUtils.generatePrivateSymmetricKey(liveFile.toFile(), true);
        liveSecret = SecurityUtils.readSecret(liveFile.toFile());
        sideFile = tempDir.resolve("encryptionPrivateKey.private.new");
        newSecret = HarmonyEncryptionKeyRotationTool.settleNewKey(sideFile);
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
        }
        connection.close();
    }

    @Test
    void encryptedRowsAreRekeyedFromTheLiveKeyToTheNewKey() throws Exception {
        Files.delete(sideFile);
        insert("smp.keystore.password", SecurityUtils.encryptStringToBase64(liveSecret, "  key-\u00e9 ${literal}  "));
        insert("smp.truststore.password", SecurityUtils.encryptStringToBase64(liveSecret, "truststore-secret"));

        assertEquals(2, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        newSecret = SecurityUtils.readSecret(sideFile.toFile());
        assertEquals("  key-\u00e9 ${literal}  ", SecurityUtils.decryptBase64ToString(newSecret, stored("smp.keystore.password")));
        assertEquals("truststore-secret", SecurityUtils.decryptBase64ToString(newSecret, stored("smp.truststore.password")));
    }

    @Test
    void aCleartextMarkedRowIsLeftAsItIs() throws Exception {
        String cleartext = SecurityUtils.DECRYPTED_TOKEN_PREFIX + "  proxy-\u00e9 ${literal}  }";
        insert("smp.proxy.password", cleartext);
        insert("smp.keystore.password", SecurityUtils.encryptStringToBase64(liveSecret, "key-secret"));

        assertEquals(1, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        assertEquals(cleartext, stored("smp.proxy.password"));
        assertEquals("key-secret", SecurityUtils.decryptBase64ToString(newSecret, stored("smp.keystore.password")));
    }

    @Test
    void nonEncryptedPropertyRowsAreLeftUntouched() throws Exception {
        insert("smp.domain.default", "harmony");

        assertEquals(0, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        assertEquals("harmony", stored("smp.domain.default"));
    }

    @Test
    void emptyEncryptedRowsAreLeftUntouched() throws Exception {
        insert("smp.keystore.password", "");

        assertEquals(0, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        assertEquals("", stored("smp.keystore.password"));
    }

    @Test
    void rerunSkipsRowsAlreadyUnderTheNewKey() throws Exception {
        insert("smp.keystore.password", SecurityUtils.encryptStringToBase64(liveSecret, "keystore-secret"));
        assertEquals(1, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        String committed = stored("smp.keystore.password");

        assertEquals(0, HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        assertEquals(committed, stored("smp.keystore.password"));
        assertEquals("keystore-secret", SecurityUtils.decryptBase64ToString(newSecret, committed));
    }

    @Test
    void undecryptableRowFailsNamingTheRow() throws Exception {
        Files.delete(sideFile);
        Path liveFile = tempDir.resolve("encryptionPrivateKey.private");
        byte[] liveBytes = Files.readAllBytes(liveFile);
        SecurityUtils.Secret strangerSecret = SecurityUtils.generatePrivateSymmetricKey(true);
        String unreadable = SecurityUtils.encryptStringToBase64(strangerSecret, "keystore-secret");
        String readable = SecurityUtils.encryptStringToBase64(liveSecret, "truststore-secret");
        insert("smp.keystore.password", unreadable);
        insert("smp.truststore.password", readable);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));

        assertTrue(failure.getMessage().contains("smp.keystore.password"));
        assertTrue(failure.getMessage().contains("does not decrypt under the live key"));
        assertFalse(Files.exists(sideFile), "an unreadable row must not establish a pending rotation");
        assertArrayEquals(liveBytes, Files.readAllBytes(liveFile));
        HarmonyEncryptionKeyRotationTool.settleNewKey(sideFile);
        byte[] sideBytes = Files.readAllBytes(sideFile);
        IllegalStateException resumedFailure = assertThrows(IllegalStateException.class,
                () -> HarmonyEncryptionKeyRotationTool.rekeyRows(connection, liveSecret, sideFile));
        assertTrue(resumedFailure.getMessage().contains("neither the live key nor the rotation key"));
        assertArrayEquals(sideBytes, Files.readAllBytes(sideFile));
        assertEquals(unreadable, stored("smp.keystore.password"));
        assertEquals(readable, stored("smp.truststore.password"));
    }

    @Test
    void theKeyFileNameFollowsTheResolverOverTheRowAndTheFeed() throws Exception {
        HarmonyProvenance noFeed = new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of());
        assertEquals(ENCRYPTION_FILENAME.getDefValue(),
                HarmonyEncryptionKeyRotationTool.readEncryptionKeyFilename(connection, noFeed));

        insert(ENCRYPTION_FILENAME.getProperty(), "row-key.private");
        assertEquals("row-key.private",
                HarmonyEncryptionKeyRotationTool.readEncryptionKeyFilename(connection, noFeed));

        String variable = "HARMONY_ENCRYPTION_KEY_FILENAME";
        Map<String, String> environment = Map.of(
                HarmonyProvenance.OPERATOR_INDEX, variable + ":" + ENCRYPTION_FILENAME.getProperty(),
                variable, "operator-key.private",
                HarmonyEnvironmentNames.publishedName(ENCRYPTION_FILENAME.getProperty()), "operator-key.private");
        HarmonyProvenance operatorFeed = new HarmonyProvenance(HarmonyProvenance.parseIndexes(environment), environment);
        assertEquals("operator-key.private",
                HarmonyEncryptionKeyRotationTool.readEncryptionKeyFilename(connection, operatorFeed));
    }

    @Test
    void settleNewKeyWritesTheSideFileOnceAndRerunsReuseIt() throws IOException {
        Path sideFile = tempDir.resolve("encryptionPrivateKey.private.new");
        HarmonyEncryptionKeyRotationTool.settleNewKey(sideFile);
        byte[] settledBytes = Files.readAllBytes(sideFile);

        HarmonyEncryptionKeyRotationTool.settleNewKey(sideFile);

        assertArrayEquals(settledBytes, Files.readAllBytes(sideFile));
        try (var files = Files.list(tempDir)) {
            assertEquals(Set.of("encryptionPrivateKey.private", "encryptionPrivateKey.private.new"),
                    files.map(path -> path.getFileName().toString()).collect(Collectors.toSet()),
                    "only the live key and side key remain");
        }
    }

    @Test
    void theSwapMakesTheSettledKeyLiveAndConsumesTheSideFile() throws IOException {
        Path liveKeyFile = tempDir.resolve("encryptionPrivateKey.private");
        SecurityUtils.generatePrivateSymmetricKey(liveKeyFile.toFile(), true);
        Path sideFile = HarmonySecurityMaterialProvisioner.rotationSideFile(liveKeyFile.toFile()).toPath();
        HarmonyEncryptionKeyRotationTool.settleNewKey(sideFile);
        byte[] settledBytes = Files.readAllBytes(sideFile);

        HarmonyEncryptionKeyRotationTool.swapNewKeyLive(sideFile, liveKeyFile);

        assertArrayEquals(settledBytes, Files.readAllBytes(liveKeyFile));
        assertFalse(Files.exists(sideFile));
    }

    @Test
    void aFailedSecondUpdateRollsBackTheFirstAndRestoresAutoCommit() throws Exception {
        String first = SecurityUtils.encryptStringToBase64(liveSecret, "keystore-secret");
        String second = SecurityUtils.encryptStringToBase64(liveSecret, "truststore-secret");
        insert("smp.keystore.password", first);
        insert("smp.truststore.password", second);
        byte[] sideBytes = Files.readAllBytes(sideFile);
        Connection failingConnection = mock(Connection.class, delegatesTo(connection));
        AtomicInteger writes = new AtomicInteger();
        doAnswer(invocation -> {
            PreparedStatement realUpdate = connection.prepareStatement(invocation.getArgument(0));
            PreparedStatement failingUpdate = mock(PreparedStatement.class, delegatesTo(realUpdate));
            doAnswer(call -> {
                if (writes.incrementAndGet() == 2) {
                    throw new SQLException("second update refused");
                }
                return realUpdate.executeUpdate();
            }).when(failingUpdate).executeUpdate();
            return failingUpdate;
        }).when(failingConnection).prepareStatement(anyString());

        SQLException refusal = assertThrows(SQLException.class,
                () -> HarmonyEncryptionKeyRotationTool.rekeyRows(failingConnection, liveSecret, sideFile));

        assertEquals("second update refused", refusal.getMessage());
        assertEquals(2, writes.get());
        assertEquals(first, stored("smp.keystore.password"));
        assertEquals(second, stored("smp.truststore.password"));
        assertArrayEquals(sideBytes, Files.readAllBytes(sideFile));
        assertTrue(connection.getAutoCommit());
    }

    @Test
    void aPasswordGivenAsAnArgumentIsTheToolsOwnFailureAndIsNeverEchoed() {
        assertEquals(List.of("Harmony encryption key rotation failed: [Unknown option [--db-password]]"),
                failureOf("--db-url", URL, "--db-user", "", "--db-password", "s3cret"));
    }

    /**
     * The invocation the rotation command makes passes the parser, an empty user included, and
     * fails on what comes next.
     */
    @Test
    void theTwoDeclaredOptionsPassTheParserAndTheToolGoesOnToItsSecurityDirectory() {
        assumeUnset("HARMONY_SECURITY_DIR", "HARMONY_DB_PASSWORD", "HARMONY_DB_PASSWORD_FILE",
                HarmonyProvenance.OPERATOR_INDEX, HarmonyProvenance.LEGACY_INDEX, HarmonyProvenance.DERIVED_INDEX,
                HarmonyProvenance.DEFAULT_INDEX, HarmonyProvenance.NATIVE_INDEX);
        assertEquals(List.of("Harmony encryption key rotation failed: [The environment variable HARMONY_SECURITY_DIR"
                + " must name the directory holding the live encryption key.]"), failureOf("--db-url", URL, "--db-user", ""));
    }

    /**
     * Runs the tool under a resolved environment and returns the lines it logged, its status
     * checked as a failure.
     */
    private static List<String> failureOf(String... arguments) {
        Logger toolLogger = (Logger) LoggerFactory.getLogger(HarmonyEncryptionKeyRotationTool.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        toolLogger.addAppender(log);
        try {
            assertEquals(HarmonyEncryptionKeyRotationTool.EXIT_ERROR, HarmonyEncryptionKeyRotationTool.run(arguments));
        } finally {
            toolLogger.detachAppender(log);
        }
        return log.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private void insert(String name, String value) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE) VALUES (?, ?)")) {
            statement.setString(1, name);
            statement.setString(2, value);
            statement.executeUpdate();
        }
    }

    private String stored(String name) throws Exception {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT PROPERTY_VALUE FROM SMP_CONFIGURATION WHERE PROPERTY_NAME = ?")) {
            statement.setString(1, name);
            try (ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getString(1);
            }
        }
    }
}
