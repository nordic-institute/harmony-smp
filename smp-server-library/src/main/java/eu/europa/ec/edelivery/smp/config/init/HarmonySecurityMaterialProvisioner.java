package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.DatabaseProperties;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreState;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyFileWriter;
import eu.europa.ec.edelivery.smp.security.material.HarmonyStoreFile;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.ERROR;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.CONFIGURATION;

/**
 * Owns the security material end to end: it decides what a boot may do with the encryption key, the
 * two identity stores and their configuration rows, and it performs the first-install generation.
 *
 * <p>The configuration rows are the durable memory of a completed provisioning, and they are
 * functional custody rather than a marker: the store passwords live in them. That is why they carry
 * the decision, and they carry it per store, so each one is judged by its own row and its own file.
 * A store with its row and its file is healthy and is only proved to still open. A store whose row
 * is there and whose file is gone refuses with the restore remediation, and that refusal is sound
 * without any arbitration: the files are written before the rows are committed, so a committed row
 * with a missing file can only mean lost disk state, never a generation in flight. Rows whose key
 * file is gone refuse ahead of all of it, because regenerating a key would orphan every value
 * encrypted under the old one.
 *
 * <p>Before any store is judged, a store the operator declares as a Base64 payload is published at
 * its effective location, or refused when nothing could validate what it would publish.
 *
 * <p>A store whose custody row is absent is resolved under arbitration. Nodes of a cluster share
 * one security directory, so concurrent first boots would otherwise each create a key and each
 * write a store over the other. That work therefore runs inside a lock directory on that shared
 * volume, and the holder re-decides in a transaction opened under the lock, so it reads the rows a
 * peer committed while it waited: a store the peer settled is validated like any provisioned store,
 * and a node that queued behind that peer otherwise becomes a no-op. A store file without a row is
 * preserved and refused whatever the lock says, because a generation that crashed and an operator's
 * half reset leave the same files behind and only the operator can tell them apart.
 *
 * <p>Under that lock a store goes one of two ways. With an operator password governing it, the
 * store file on disk is the operator's own material: the password is proved against it and the
 * installation adopts it, writing the same rows a generation would have written, so every install
 * converges to the one steady state. Without one, the store is generated.
 *
 * <p>Inside the lock the material is written in the order that makes a failure recoverable, and the
 * rows commit before the lock releases, so whoever takes the lock next reads them committed.
 */
public final class HarmonySecurityMaterialProvisioner {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonySecurityMaterialProvisioner.class);

    static final String CREDENTIALS_FILE_NAME = "initial-identity-store-credentials";
    static final String ROTATION_SIDE_FILE_SUFFIX = ".new";

    public static File rotationSideFile(File keyFile) {
        return new File(keyFile.getParentFile(), keyFile.getName() + ROTATION_SIDE_FILE_SUFFIX);
    }

    /** A generation lock not refreshed for this long belongs to a holder that is gone. */
    static final Duration LOCK_STALE_AFTER = Duration.ofSeconds(300);
    /** How long a node waiting for the generation lock sleeps between attempts. */
    static final Duration LOCK_POLL_INTERVAL = Duration.ofSeconds(3);
    /**
     * How long a node waits for the generation lock before giving up and reporting the directory.
     */
    static final Duration LOCK_DEADLINE = Duration.ofSeconds(600);

    /** The signing identity the generated keystore takes, and where its public half is exported. */
    static final String IDENTITY_CERT_DN_VARIABLE = "HARMONY_IDENTITY_CERT_DN";
    static final String IDENTITY_KEY_ALIAS_VARIABLE = "HARMONY_IDENTITY_KEY_ALIAS";
    static final String IDENTITY_CERT_PATH_VARIABLE = "HARMONY_IDENTITY_CERT_PATH";

    /** The variables an operator delivers a whole store through, decoded here at every start. */
    static final String KEYSTORE_PAYLOAD_VARIABLE = "HARMONY_IDENTITY_KEYSTORE_B64";
    static final String TRUSTSTORE_PAYLOAD_VARIABLE = "HARMONY_IDENTITY_TRUSTSTORE_B64";
    static final String KEYSTORE_PASSWORD_VARIABLE = "HARMONY_IDENTITY_KEYSTORE_PASSWORD";
    static final String TRUSTSTORE_PASSWORD_VARIABLE = "HARMONY_IDENTITY_TRUSTSTORE_PASSWORD";

    /**
     * Every row this provisioning writes. They pin the installation to the files and formats it
     * actually uses, so they are state rather than a stored copy of a default, and no offline pass
     * may remove them for holding a value that happens to equal the factory default of the day. The
     * boot decision reads them, so a pass that removed one would not leave a tidier installation
     * but a store this class can no longer tell from one that was lost.
     */
    public static final Set<String> PROVISIONED_ROW_PROPERTIES = propertyKeys(
            ENCRYPTION_FILENAME,
            KEYSTORE_TYPE, KEYSTORE_FILENAME, KEYSTORE_PASSWORD,
            TRUSTSTORE_TYPE, TRUSTSTORE_FILENAME, TRUSTSTORE_PASSWORD);

    /**
     * The subset that records a completed provisioning: the store passwords are the custody itself,
     * and the key file name is what makes them readable. Each store's own password row carries that
     * store's decision, and the presence of any row of this set is what says a provisioning
     * completed here at all. Because these rows are the signal, nothing may retire them behind this
     * class's back.
     */
    public static final Set<String> SECURITY_ROW_PROPERTIES =
            propertyKeys(ENCRYPTION_FILENAME, KEYSTORE_PASSWORD, TRUSTSTORE_PASSWORD);

    /**
     * The two identity stores this class owns, each with the configuration rows that say how it
     * opens and where it lives. Every per-store step reads its store through this descriptor, so
     * the three property names travel together and no step can pick a mismatched trio.
     */
    enum ManagedStore {
        KEYSTORE(KEYSTORE_PASSWORD, KEYSTORE_TYPE, KEYSTORE_FILENAME, "keystore",
                KEYSTORE_PAYLOAD_VARIABLE, KEYSTORE_PASSWORD_VARIABLE),
        TRUSTSTORE(TRUSTSTORE_PASSWORD, TRUSTSTORE_TYPE, TRUSTSTORE_FILENAME, "truststore",
                TRUSTSTORE_PAYLOAD_VARIABLE, TRUSTSTORE_PASSWORD_VARIABLE);

        private final SMPPropertyEnum password;
        private final SMPPropertyEnum type;
        private final SMPPropertyEnum filename;
        private final String label;
        private final String payloadVariable;
        private final String passwordVariable;

        ManagedStore(SMPPropertyEnum password, SMPPropertyEnum type, SMPPropertyEnum filename, String label,
                     String payloadVariable, String passwordVariable) {
            this.password = password;
            this.type = type;
            this.filename = filename;
            this.label = label;
            this.payloadVariable = payloadVariable;
            this.passwordVariable = passwordVariable;
        }

        /** The variable a whole store arrives through as Base64. */
        String payloadVariable() {
            return payloadVariable;
        }

        /** The operator variable that supplies this store's password, named in a refusal. */
        String passwordVariable() {
            return passwordVariable;
        }

        /**
         * The custody row: the encrypted password, which is what records the store as provisioned.
         */
        SMPPropertyEnum password() {
            return password;
        }

        SMPPropertyEnum type() {
            return type;
        }

        SMPPropertyEnum filename() {
            return filename;
        }

        /** The name the operator reads in a refusal. */
        String label() {
            return label;
        }

        /** The name the operator reads beside a delivered password. */
        String deliveryLabel() {
            return switch (this) {
                case KEYSTORE -> "Keystore password";
                case TRUSTSTORE -> "Truststore password";
            };
        }
    }

    private final File securityFolder;
    private final SMPEnvironmentProperties environmentProperties;
    private final HarmonyProvenance provenance;
    private final HarmonyBootTransactions transactions;
    private final UnaryOperator<String> environmentReader;

    HarmonySecurityMaterialProvisioner(File securityFolder, SMPEnvironmentProperties environmentProperties,
                                       HarmonyProvenance provenance,
                                       HarmonyBootTransactions transactions) {
        this(securityFolder, environmentProperties, provenance, transactions, System::getenv);
    }

    /**
     * The environment reader covers the process-environment values a decision of this class depends
     * on: the signing identity of a store it generates, where the certificate is exported and the
     * payloads that deliver a whole store. Reads that name a node rather than decide anything, such
     * as the holder recorded in the generation lock, take the environment directly.
     */
    HarmonySecurityMaterialProvisioner(File securityFolder, SMPEnvironmentProperties environmentProperties,
                                       HarmonyProvenance provenance,
                                       HarmonyBootTransactions transactions,
                                       UnaryOperator<String> environmentReader) {
        this.securityFolder = securityFolder;
        this.environmentProperties = environmentProperties;
        this.provenance = provenance;
        this.transactions = transactions;
        this.environmentReader = environmentReader;
    }

    /**
     * Brings the security material to a state this boot may serve, one store at a time: what is
     * provisioned is proved to still open and kept, what the operator brought with its password is
     * adopted, and what a first install lacks is generated. Idempotent across restarts and safe
     * against concurrent first boots of a cluster.
     *
     * @param databaseRows the store rows this boot read, the completion signal of a past
     * provisioning
     * @throws SMPRuntimeException on a refused state (a pending rotation, a missing key, a payload
     *                             nothing could validate, a missing store, an operator half reset, a
     *                             lost store, or a store that does not open)
     */
    public void provision(Properties databaseRows) {
        File encryptionKeyFile = effectiveFile(ENCRYPTION_FILENAME, databaseRows);
        File pendingKey = rotationSideFile(encryptionKeyFile);
        if (pendingKey.exists()) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "An interrupted encryption-key rotation left [" + pendingKey + "] beside the key at ["
                            + encryptionKeyFile + "]: the stored values may already be encrypted under the new key"
                            + " while the old one is still live. Re-run harmony-rotate-encryption-key to complete"
                            + " the rotation before starting the service.");
        }
        boolean firstReadHadCustodyRows = hasCustodyRows(databaseRows);
        if (firstReadHadCustodyRows) {
            // the key gate first: with custody rows present, a missing key is the more precise
            // diagnosis and the more urgent one, since every stored secret is unreadable without it
            requireEncryptionKey(encryptionKeyFile);
        }

        // a declared payload is the store's truth while it stays declared, so it lands before the
        // decision reads the files, outside the lease: identical bytes across the nodes make the
        // rename the only exclusion it needs
        for (ManagedStore store : ManagedStore.values()) {
            replayDeclaredPayload(store, databaseRows);
        }

        // a store whose custody row is there is settled and never contends for anything, and a
        // store whose row is absent is resolved under the arbitration, which is also where the
        // evidence of an unfinished generation lives
        List<ManagedStore> provisioned = new ArrayList<>();
        List<ManagedStore> arbitrated = new ArrayList<>();
        for (ManagedStore store : ManagedStore.values()) {
            switch (HarmonySecurityMaterialDecision.decide(storeState(store, databaseRows), firstReadHadCustodyRows)) {
                case VALIDATE_KEEP -> provisioned.add(store);
                case FAIL_MISSING_STORES -> throw missingStoreRefusal(store, databaseRows);
                case GENERATE, VALIDATE_ADOPT, FAIL_HALF_RESET, FAIL_STORE_LOST -> arbitrated.add(store);
            }
        }

        keepProvisionedStores(databaseRows, provisioned, encryptionKeyFile);
        if (arbitrated.isEmpty()) {
            // a settled installation contends for nothing, and what it may still find is the claim
            // of a generation that died after committing: coordination residue, removed under the
            // lease
            HarmonyGenerationLock.clearCompletedGenerationClaim(securityFolder.toPath());
            return;
        }
        LOG.info("The security material of at least one store is not settled, taking the generation lock in [{}]",
                securityFolder);
        generateUnderArbitration(firstReadHadCustodyRows, arbitrated);
    }

    /**
     * Publishes the store an operator declares as a Base64 payload at its effective location, or
     * leaves the file alone when the bytes already match. A payload for a store that has neither a
     * supplied password nor a password row of its own is refused before anything is written: the
     * decision that follows could validate nothing against it, and a published store nobody can
     * open would read as a half reset at the next start. Whether the source does open the store is
     * the decision's own question. A payload that does not decode, a file that cannot be compared
     * and a destination that cannot be replaced whole refuse with the file as it was.
     */
    private void replayDeclaredPayload(ManagedStore store, Properties databaseRows) {
        String payload = environmentReader.apply(store.payloadVariable());
        if (StringUtils.isBlank(payload)) {
            return;
        }
        Path destination = effectiveFile(store.filename(), databaseRows).toPath();
        if (operatorFeed(store).isEmpty() && !databaseRows.containsKey(store.password().getProperty())) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The payload " + store.payloadVariable() + " delivers the " + store.label() + " for ["
                            + destination.toAbsolutePath() + "], but no password is supplied for it and it has no"
                            + " password row of its own, so nothing could validate the store it would publish."
                            + " Supply " + store.passwordVariable() + " or its _FILE pointer, or let the row a"
                            + " previous start recorded stand. The file at that location was left as it is.");
        }
        byte[] declared;
        try {
            // whitespace is the one freedom a wrapped payload takes: space, tab, line feed,
            // vertical tab, form feed and carriage return are removed before decoding, and any
            // other character outside the alphabet is a corrupt payload and never a store
            declared = Base64.getDecoder().decode(payload.replaceAll("\\s", ""));
        } catch (IllegalArgumentException undecodable) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The payload " + store.payloadVariable() + " for the " + store.label() + " at ["
                            + destination.toAbsolutePath() + "] is not valid Base64, so the store was left as it is.");
        }
        if (Files.exists(destination)) {
            byte[] current;
            try {
                current = Files.readAllBytes(destination);
            } catch (IOException unreadable) {
                throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                        "The " + store.label() + " at [" + destination.toAbsolutePath()
                                + "] could not be compared with the payload " + store.payloadVariable()
                                + ", so it was left as it is: " + unreadable.getMessage());
            }
            if (Arrays.equals(current, declared)) {
                LOG.info("The payload {} equals the {} at [{}]: nothing published.", store.payloadVariable(),
                        store.label(), destination);
                return;
            }
        }
        try {
            HarmonyFileWriter.writeAtomically(destination, declared, HarmonyFileWriter.SERVICE_GROUP_READABLE);
        } catch (RuntimeException writeFailure) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The payload " + store.payloadVariable() + " could not be published at ["
                            + destination.toAbsolutePath() + "]: " + writeFailure.getMessage());
        }
        LOG.info("The payload {} was published as the {} at [{}].", store.payloadVariable(), store.label(),
                destination);
    }

    /**
     * What the medium says about one store: its own custody row, its operator feed and its file.
     */
    private StoreState storeState(ManagedStore store, Properties databaseRows) {
        return new StoreState(databaseRows.containsKey(store.password().getProperty()),
                operatorFeed(store).isPresent(),
                effectiveFile(store.filename(), databaseRows).exists());
    }

    /**
     * Proves every provisioned store still opens under the password this boot resolves for it, and
     * keeps its row current when an operator re-keyed the store and updated their variable. A store
     * provisioned before this boot contends for nothing, so this runs outside the lock, on every
     * boot. Under the lock, every settled store runs through it again over the rows read there,
     * including stores this node's first read already kept.
     */
    private void keepProvisionedStores(Properties databaseRows, List<ManagedStore> provisioned,
                                       File encryptionKeyFile) {
        if (provisioned.isEmpty()) {
            return;
        }
        SecurityUtils.Secret secret = SecurityUtils.readSecret(encryptionKeyFile);
        for (ManagedStore store : provisioned) {
            String password = storePassword(store, databaseRows, secret);
            requireStoreOpens(store, databaseRows, password);
            refreshOperatorPassword(store, databaseRows, secret, password);
        }
        LOG.debug("The provisioned security material is present and opens");
    }

    /**
     * Settles under the shared-volume lock every store whose custody row is absent. Every settled
     * store is validated against the rows read under the lock, including stores this node's first
     * read already kept. A refusal releases the lock before it travels.
     *
     * @param firstReadHadCustodyRows whether this boot's own read saw any custody row, so the key
     * gate
     *                            runs under the lock when the rows read there carry what it did not
     * @param arbitrated stores the first read left to arbitration, used only for peer attribution
     */
    private void generateUnderArbitration(boolean firstReadHadCustodyRows, List<ManagedStore> arbitrated) {
        createSecurityFolder();
        HarmonyGenerationLock lock = HarmonyGenerationLock.acquire(securityFolder.toPath(),
                LOCK_STALE_AFTER, LOCK_POLL_INTERVAL, LOCK_DEADLINE);
        try {
            Arbitration decision = transactions.inNewTransaction(
                    entityManager -> decideUnderLock(new DatabaseProperties(entityManager), arbitrated));
            File encryptionKeyFile = effectiveFile(ENCRYPTION_FILENAME, decision.committedRows());
            if (!firstReadHadCustodyRows && hasCustodyRows(decision.committedRows())) {
                // a peer provisioned while this node waited: the stored secrets it committed are
                // unreadable without the key, the same gate the first read would have run
                requireEncryptionKey(encryptionKeyFile);
            }
            keepProvisionedStores(decision.committedRows(), decision.settledStores(), encryptionKeyFile);
            if (decision.toAdopt().isEmpty() && decision.toGenerate().isEmpty()) {
                return;
            }
            try {
                transactions.runInNewTransaction(entityManager -> writeMaterial(entityManager,
                        decision.committedRows(), encryptionKeyFile, decision.toAdopt(), decision.toGenerate(),
                        lock));
            } catch (RuntimeException provisioningFailure) {
                compensateFailedGeneration(decision.toGenerate());
                throw provisioningFailure;
            }
        } finally {
            lock.release();
        }
    }

    /**
     * One compensation for the whole write, its commit included: a store file surviving a failed
     * generation would read as an operator's half reset on the next start. Only what this pass
     * built is removed, never a store the operator brought, and only what is durably absent: the
     * rows are re-read in a unit of their own first, because a commit the database completed while
     * its answer was lost leaves rows whose stores must stay, and a re-read that fails removes
     * nothing and names what it left for the operator to judge.
     */
    private void compensateFailedGeneration(List<ManagedStore> generated) {
        Properties durableRows;
        try {
            durableRows = transactions.inNewTransaction(DatabaseProperties::new);
        } catch (RuntimeException rereadFailure) {
            LOG.warn("The generation failed and the configuration rows could not be re-read ([{}]), so the"
                            + " store files this start wrote are left in place for the operator to judge: {}",
                    rereadFailure.getMessage(), generated.stream()
                            .map(store -> effectiveFile(store.filename(), new Properties()).getAbsolutePath())
                            .toList());
            return;
        }
        List<ManagedStore> withoutRows = generated.stream()
                .filter(store -> !durableRows.containsKey(store.password().getProperty()))
                .toList();
        deleteStoreFiles(durableRows, withoutRows);
    }

    /** What the re-decision under the lock resolved, over the rows it read there. */
    private record Arbitration(DatabaseProperties committedRows, List<ManagedStore> settledStores,
                               List<ManagedStore> toAdopt, List<ManagedStore> toGenerate) {
    }

    private Arbitration decideUnderLock(DatabaseProperties committedRows, List<ManagedStore> arbitrated) {
        boolean committedRowsHaveCustody = hasCustodyRows(committedRows);
        List<ManagedStore> settledStores = new ArrayList<>();
        List<ManagedStore> toAdopt = new ArrayList<>();
        List<ManagedStore> toGenerate = new ArrayList<>();
        for (ManagedStore store : ManagedStore.values()) {
            switch (HarmonySecurityMaterialDecision.decide(storeState(store, committedRows), committedRowsHaveCustody)) {
                case VALIDATE_KEEP -> {
                    if (arbitrated.contains(store)) {
                        LOG.info("Another node settled the {} while this one waited", store.label());
                    }
                    settledStores.add(store);
                }
                case VALIDATE_ADOPT -> toAdopt.add(store);
                case GENERATE -> toGenerate.add(store);
                case FAIL_MISSING_STORES -> throw missingStoreRefusal(store, committedRows);
                case FAIL_STORE_LOST -> throw storeLostRefusal(store);
                case FAIL_HALF_RESET -> throw halfResetRefusal(committedRows);
            }
        }
        return new Arbitration(committedRows, settledStores, toAdopt, toGenerate);
    }

    /**
     * Creates and records the material in the order that makes a failure recoverable: the key, then
     * the passwords delivered to the operator while no store of this pass exists yet, then the rows
     * of the stores the operator brought, then the stores this pass builds, with their rows riding
     * this unit's own transaction, which commits while the generation lock is still held. The
     * caller removes what this pass built on any failure, so the next start finds a clean install
     * rather than a half state.
     */
    private void writeMaterial(EntityManager entityManager, Properties databaseRows, File encryptionKeyFile,
                               List<ManagedStore> toAdopt, List<ManagedStore> toGenerate, HarmonyGenerationLock lock) {
        boolean devMode = environmentProperties.isSMPStartupInDevMode();
        if (devMode) {
            LOG.warn("***********************************************************************");
            LOG.warn("WARNING: The SMP is started in DEVELOPMENT mode!");
            LOG.warn("***********************************************************************");
        }

        createEncryptionKey(encryptionKeyFile);
        lock.recordProgress();
        SecurityUtils.Secret secret = SecurityUtils.readSecret(encryptionKeyFile);

        Map<ManagedStore, StoreToken> tokens = new EnumMap<>(ManagedStore.class);
        Map<String, String> delivery = new LinkedHashMap<>();
        for (ManagedStore store : toGenerate) {
            StoreToken token = resolveStoreToken(store.password(), databaseRows, secret, devMode);
            tokens.put(store, token);
            if (token.generated() != null) {
                delivery.put(store.deliveryLabel(), token.generated());
            }
        }
        deliverGeneratedPasswords(delivery);
        lock.recordProgress();

        SMPConfigurationInitializer rowWriter = new SMPConfigurationInitializer(entityManager, provenance);
        rowWriter.storeProperty(ENCRYPTION_FILENAME, encryptionKeyFile.getName());
        for (ManagedStore store : toAdopt) {
            adoptStore(store, databaseRows, secret, rowWriter);
            lock.recordProgress();
        }

        // the truststore is built first, so a keystore that cannot be built leaves exactly one
        // store file behind for the caller's compensation to remove
        if (tokens.containsKey(ManagedStore.TRUSTSTORE)) {
            storeBuilder(ManagedStore.TRUSTSTORE)
                    .outputFolder(securityFolder)
                    .secret(secret)
                    .encryptedToken(tokens.get(ManagedStore.TRUSTSTORE).encrypted())
                    .initPropertyService(rowWriter)
                    .build();
            lock.recordProgress();
        }

        if (tokens.containsKey(ManagedStore.KEYSTORE)) {
            KeyStore keystore = storeBuilder(ManagedStore.KEYSTORE)
                    .outputFolder(securityFolder)
                    .signingIdentity(requiredIdentityCertificateSubject(), requiredIdentityKeyAlias())
                    .secret(secret)
                    .encryptedToken(tokens.get(ManagedStore.KEYSTORE).encrypted())
                    .initPropertyService(rowWriter)
                    .build();
            lock.recordProgress();
            exportGeneratedIdentityCertificate(keystore);
        }
    }

    /**
     * The subject of the signing certificate this pass is about to generate. It is an operator
     * input with a catalog default, so a blank value can only mean the resolution did not reach
     * this process, and generating material under a placeholder subject would leave every peer
     * trusting a certificate that names nobody.
     */
    private String requiredIdentityCertificateSubject() {
        String subject = environmentReader.apply(IDENTITY_CERT_DN_VARIABLE);
        if (StringUtils.isBlank(subject)) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The subject of the signing certificate is not set: " + IDENTITY_CERT_DN_VARIABLE
                            + " is empty and the platform is about to generate the signing keystore. Set the"
                            + " variable, or bring your own keystore with its password.");
        }
        return subject;
    }

    private String requiredIdentityKeyAlias() {
        String alias = environmentReader.apply(IDENTITY_KEY_ALIAS_VARIABLE);
        if (StringUtils.isBlank(alias)) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The alias of the signing key is not set: " + IDENTITY_KEY_ALIAS_VARIABLE
                            + " is empty and the platform is about to generate the signing keystore.");
        }
        return alias;
    }

    /**
     * Exports the public half of the signing entry this pass just generated, once, as a convenience
     * for the operator who hands it to peers. Nothing reads the file back, compares it or repairs
     * it at a later start: a store the operator supplied has no export, and an entry replaced
     * through the console leaves the file stale or absent. A failure to write it never refuses the
     * boot.
     */
    private void exportGeneratedIdentityCertificate(KeyStore keystore) {
        String alias = environmentReader.apply(IDENTITY_KEY_ALIAS_VARIABLE);
        String exported = environmentReader.apply(IDENTITY_CERT_PATH_VARIABLE);
        if (StringUtils.isBlank(alias) || StringUtils.isBlank(exported)) {
            LOG.warn("The identity certificate is not exported: {} or {} is empty",
                    IDENTITY_KEY_ALIAS_VARIABLE, IDENTITY_CERT_PATH_VARIABLE);
            return;
        }
        Path target = Paths.get(exported);
        try {
            HarmonyStoreFile.writeCertificate(target, HarmonyStoreFile.certificateOf(keystore, alias));
            LOG.info("Exported the identity certificate to [{}]", target);
        } catch (RuntimeException failure) {
            LOG.error("The identity certificate could not be exported to [{}]", target, failure);
        }
    }

    /**
     * Records a store the operator brought as this installation's own. The password they provided
     * has just opened it, which is the proof the material is theirs, so the rows a generation would
     * have written are written now: from here the store is ordinary provisioned material. The row
     * holds exactly the characters that opened the store, whatever they are, because nothing is
     * being created here.
     */
    private void adoptStore(ManagedStore store, Properties databaseRows, SecurityUtils.Secret secret,
                            SMPConfigurationInitializer rowWriter) {
        String password = storePassword(store, databaseRows, secret);
        requireStoreOpens(store, databaseRows, password);
        rowWriter.storeProperty(store.type(), effectiveValue(store.type(), databaseRows));
        rowWriter.storeProperty(store.password(), SecurityUtils.encryptStringToBase64(secret, password));
        rowWriter.storeProperty(store.filename(), SMPKeystoreConfBuilder.storedStoreLocation(
                securityFolder, effectiveFile(store.filename(), databaseRows).toPath()));
        LOG.info("Adopted the {} the operator placed at [{}]", store.label(),
                effectiveFile(store.filename(), databaseRows).getAbsolutePath());
    }

    /**
     * Proves the store on disk opens under the password this boot resolved for it, which is the
     * only check that catches a password and a store that drifted apart. It runs in both custody
     * lanes and on every boot, and the refusal names the channel the password came from.
     */
    private void requireStoreOpens(ManagedStore store, Properties databaseRows, String password) {
        File storeFile = effectiveFile(store.filename(), databaseRows);
        try (InputStream storeStream = Files.newInputStream(storeFile.toPath())) {
            KeyStore keyStore = KeyStore.getInstance(effectiveValue(store.type(), databaseRows));
            keyStore.load(storeStream, password.toCharArray());
        } catch (IOException | GeneralSecurityException doesNotOpen) {
            throw operatorFeed(store)
                    .map(feed -> operatorPasswordRefusal(store, storeFile, feed))
                    .orElseGet(() -> storedPasswordRefusal(store, storeFile));
        }
    }

    /**
     * Keeps the row current when an operator re-keyed their store and updated their variable: the
     * row is the way back the day the variable is removed, so a stale one would refuse a boot that
     * should work. Only an operator governed password refreshes, only after the store opened under
     * it, and only when the two really differ. The re-check under the write lock makes a peer that
     * refreshed first a no-op instead of a second write.
     */
    private void refreshOperatorPassword(ManagedStore store, Properties databaseRows,
                                         SecurityUtils.Secret secret, String validated) {
        String property = store.password().getProperty();
        if (operatorFeed(store).isEmpty()
                || rowAlreadyHolds(databaseRows.getProperty(property), validated, secret)) {
            return;
        }
        transactions.runInNewTransaction(entityManager -> {
            // the first statement of this transaction, so it waits for a peer's refresh and then
            // reads what that peer committed
            DBConfiguration row = entityManager.find(DBConfiguration.class, property,
                    LockModeType.PESSIMISTIC_WRITE);
            if (row == null || rowAlreadyHolds(row.getValue(), validated, secret)) {
                // a peer refreshed it between this node's read and this lock
                return;
            }
            row.setValue(SecurityUtils.encryptStringToBase64(secret, validated));
            row.setLastUpdatedOn(OffsetDateTime.now());
            entityManager.merge(row);
            LOG.info("The {} password row now holds the value the operator variable carries", store.label());
        });
    }

    /**
     * Whether the row already holds this password. A row that will not decrypt under the live key
     * answers no, which sends it through the refresh that repairs it with the value the store on
     * disk has just proved.
     */
    private static boolean rowAlreadyHolds(String rowValue, String password, SecurityUtils.Secret secret) {
        if (rowValue == null) {
            return false;
        }
        try {
            return password.equals(SecurityUtils.decryptBase64ToString(secret, rowValue));
        } catch (RuntimeException notUnderThisKey) {
            return false;
        }
    }

    /**
     * The cleartext password of one store, resolved and unwrapped once for everything that needs
     * it: an operator feed arrives in the envelope the curated channel wraps secrets in, and a
     * stored row arrives encrypted under this installation's key. A row that will not decrypt is
     * the same fact for the operator as a store that will not open, so it refuses the same way.
     */
    private String storePassword(ManagedStore store, Properties databaseRows, SecurityUtils.Secret secret) {
        String effective = effectiveValue(store.password(), databaseRows);
        if (SecurityUtils.isNonEncryptedValue(effective)) {
            return SecurityUtils.getNonEncryptedValue(effective);
        }
        try {
            return SecurityUtils.decryptBase64ToString(secret, effective);
        } catch (RuntimeException notUnderThisKey) {
            throw storedPasswordRefusal(store, effectiveFile(store.filename(), databaseRows));
        }
    }

    /** The environment feed governing one store's password, empty when the platform holds it. */
    private Optional<Feed> operatorFeed(ManagedStore store) {
        return provenance.aboveStoreFeed(store.password().getProperty());
    }

    private static SMPKeystoreConfBuilder storeBuilder(ManagedStore store) {
        return SMPKeystoreConfBuilder.create()
                .propertySecurityToken(store.password())
                .propertyType(store.type())
                .propertyFilename(store.filename());
    }

    /**
     * One store password on its way to the store: always encrypted, and cleartext only when
     * generated here.
     */
    record StoreToken(String encrypted, String generated) {

        /**
         * Says whether each password is there, never what it is. The synthesized representation
         * would carry the generated password in cleartext into whatever prints the record.
         */
        @Override
        public String toString() {
            return "StoreToken[encrypted=" + (encrypted == null ? "not set" : "set")
                    + ", generated=" + (generated == null ? "not set" : "set") + "]";
        }
    }

    /**
     * The store password to use: an operator preset resolved through the ladder (including the
     * {@code {DEC}{...}} envelope the curated channel wraps secrets in), or a fresh random one when
     * no source carries one. The ladder runs without the enum's factory floor here, because that
     * floor is the empty string and an empty preset is a value the operator supplied, not the
     * absence that permits generation: it refuses the creation and falls back to nothing. Only a
     * generated password is delivered to the operator, since a preset one is already theirs.
     */
    private StoreToken resolveStoreToken(SMPPropertyEnum property, Properties databaseRows,
                                         SecurityUtils.Secret secret, boolean devMode) {
        String preset = HarmonyConfigurationResolver.effectiveRawValue(property, databaseRows, provenance, null);
        if (preset != null) {
            String password = preset;
            if (!preset.isEmpty()) {
                password = SecurityUtils.isNonEncryptedValue(preset)
                        ? SecurityUtils.getNonEncryptedValue(preset)
                        : SecurityUtils.decryptBase64ToString(secret, preset);
            }
            requireNewStorePassword(property, password);
            return new StoreToken(SecurityUtils.encryptWrappedToken(secret, preset), null);
        }
        String generated = SecurityUtils.generateAuthenticationToken(devMode);
        return new StoreToken(SecurityUtils.encryptStringToBase64(secret, generated), generated);
    }

    /**
     * Delivers to the operator the store passwords this pass generated. The value is otherwise at
     * rest only in its encrypted row, so this file is the only place it can be read from, and it is
     * written before any store of this pass exists: a delivery that fails aborts an install that
     * has nothing to unwind. An adopted store contributes no entry, because its password is already
     * the operator's.
     */
    private void deliverGeneratedPasswords(Map<String, String> entries) {
        if (entries.isEmpty()) {
            return;
        }
        HarmonyInitialCredentialsFile.write(credentialsFile(), "Harmony SMP initial identity store credentials",
                entries);
    }

    /**
     * Whether this installation holds any custody row. Two callers read it and they read it for the
     * same fact: the encryption key gate, which only a provisioned installation must pass, and the
     * per-store decision, where it is what keeps a generation from running over the remains of a
     * store that was lost.
     */
    private static boolean hasCustodyRows(Properties databaseRows) {
        return SECURITY_ROW_PROPERTIES.stream().anyMatch(databaseRows::containsKey);
    }

    private static Set<String> propertyKeys(SMPPropertyEnum... properties) {
        return Arrays.stream(properties).map(SMPPropertyEnum::getProperty)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Creates the encryption key with fresh random material through the native {@code
     * SecurityUtils} writer, the single format authority, filling the temporary file the atomic
     * write hands it so a concurrent reader never sees a half-written key. A key left by a
     * generation that did not finish is kept: no row references it yet, so it is as good as a new
     * one.
     */
    private void createEncryptionKey(File keyFile) {
        if (keyFile.exists()) {
            LOG.debug("The encryption key [{}] exists", keyFile.getAbsolutePath());
            return;
        }
        try {
            HarmonyFileWriter.writeAtomically(keyFile.toPath(),
                    temp -> SecurityUtils.generatePrivateSymmetricKey(temp.toFile(), true),
                    HarmonyFileWriter.OWNER_ONLY);
        } catch (RuntimeException writeFailure) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not write the encryption key [" + keyFile.getAbsolutePath() + "]: " + writeFailure.getMessage());
        }
        LOG.info("Generated the encryption key at [{}]", keyFile.getAbsolutePath());
    }

    private void requireEncryptionKey(File keyFile) {
        if (keyFile.exists()) {
            return;
        }
        throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The configuration store holds security material but its encryption key ["
                        + keyFile.getAbsolutePath() + "] is missing. Every stored secret was encrypted with that key "
                        + "and no other key can read them. Restore the security folder from a backup of this "
                        + "installation, or perform the documented reset (delete the security configuration rows and "
                        + "the store files) to provision new material on the next start. Refusing to start with "
                        + "unreadable secrets.");
    }

    /**
     * A password the operator presets for material this run creates must be nonempty and printable
     * ASCII, whatever the store format is. An empty one is a value the operator supplied and never
     * an absence, so it refuses the creation instead of letting another source or a generated
     * password stand in. Two store formats reject anything outside printable ASCII outright, and a
     * store of the remaining one cannot move to the format the platform defaults to without being
     * re-keyed first, so material is never created under such a password. Refusing here names the
     * rule and the property, instead of letting the store builder fail on the platform's own limit.
     */
    private static void requireNewStorePassword(SMPPropertyEnum property, String password) {
        if (password.isEmpty()) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The password provided for [" + property.getProperty() + "] is empty and the platform is"
                            + " about to create the store it protects. A nonempty password is required to create"
                            + " it: provide one, or leave the value unset to have one generated.");
        }
        if (HarmonyStoreFile.isPrintableAscii(password)) {
            return;
        }
        throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The password provided for [" + property.getProperty() + "] carries characters outside"
                        + " printable ASCII. Store material is never created under such a password:"
                        + " provide one in printable ASCII, or leave the value unset to have one"
                        + " generated.");
    }

    private SMPRuntimeException missingStoreRefusal(ManagedStore store, Properties databaseRows) {
        File storeFile = effectiveFile(store.filename(), databaseRows);
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The configuration store holds security material but a store file is missing: the "
                        + store.label() + " [" + storeFile.getAbsolutePath()
                        + "]. Restore the security folder from a backup of this installation, or perform the "
                        + "documented reset (delete the security configuration rows and the store files) to "
                        + "provision new material on the next start. Refusing to provision over an existing "
                        + "installation.");
    }

    private SMPRuntimeException halfResetRefusal(Properties databaseRows) {
        File keystoreFile = effectiveFile(ManagedStore.KEYSTORE.filename(), databaseRows);
        File truststoreFile = effectiveFile(ManagedStore.TRUSTSTORE.filename(), databaseRows);
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "Store files exist without their configuration rows (keystore ["
                        + keystoreFile.getAbsolutePath() + "] exists: " + keystoreFile.exists()
                        + ", truststore [" + truststoreFile.getAbsolutePath() + "] exists: " + truststoreFile.exists()
                        + "). This is an incomplete reset, or a restore that is still in progress. Remove the store "
                        + "files to provision new material on the next start, or restore the configuration rows "
                        + "together with the files. Refusing to overwrite the existing files. If these stores are "
                        + "yours, provide their passwords through the environment "
                        + "(" + ManagedStore.KEYSTORE.passwordVariable() + ", "
                        + ManagedStore.TRUSTSTORE.passwordVariable() + " or their _FILE "
                        + "pointers) and the platform will validate and adopt them on the next start.");
    }

    private static SMPRuntimeException storeLostRefusal(ManagedStore store) {
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The configuration store records provisioned security material, but the " + store.label()
                        + " custody row and its store file are both missing. This installation lost part of its "
                        + "security state, by a partial restore, manual changes or a migration defect. Restore the "
                        + "database and the security folder from the same backup, or perform the documented reset "
                        + "(delete the security configuration rows and the store files).");
    }

    private static SMPRuntimeException operatorPasswordRefusal(ManagedStore store, File storeFile, Feed feed) {
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The " + store.label() + " at '" + storeFile.getAbsolutePath() + "' does not open with the "
                        + "operator-provided password (" + feed.variableName() + "). Verify the password matches "
                        + "the store, or remove the variable to let the platform manage the store.");
    }

    private static SMPRuntimeException storedPasswordRefusal(ManagedStore store, File storeFile) {
        return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                "The " + store.label() + " at '" + storeFile.getAbsolutePath() + "' does not open with its stored "
                        + "password. The configuration rows and the store files disagree. Restore the security "
                        + "folder and the database from the same backup, or perform the documented reset (delete "
                        + "the security configuration rows and the store files).");
    }

    private void createSecurityFolder() {
        if (securityFolder.exists()) {
            return;
        }
        if (!securityFolder.mkdirs()) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "The security folder [" + securityFolder.getAbsolutePath()
                            + "] does not exist and it cannot be created");
        }
        LOG.info("Created the security folder [{}]", securityFolder.getAbsolutePath());
    }

    private void deleteStoreFiles(Properties databaseRows, List<ManagedStore> stores) {
        for (ManagedStore store : stores) {
            File storeFile = effectiveFile(store.filename(), databaseRows);
            try {
                Files.deleteIfExists(storeFile.toPath());
            } catch (IOException deleteFailure) {
                LOG.warn("Could not remove the store file [{}]: [{}]", storeFile.getAbsolutePath(),
                        deleteFailure.getMessage());
            }
        }
    }

    /**
     * The effective value of one property before the configuration cache exists, through the one
     * ladder.
     */
    private String effectiveValue(SMPPropertyEnum property, Properties databaseRows) {
        return HarmonyConfigurationResolver.effectiveRawValue(property, databaseRows, provenance, property.getDefValue());
    }

    private File effectiveFile(SMPPropertyEnum property, Properties databaseRows) {
        return securityFolder.toPath().resolve(effectiveValue(property, databaseRows)).toFile();
    }

    /**
     * The delivery target for generated store passwords, in the credential class of the security
     * directory the deployment already keeps this material in. On a cluster that directory is
     * shared, so the operator reads the delivery from any node instead of hunting for the one that
     * generated it.
     */
    private Path credentialsFile() {
        return securityFolder.toPath().resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(CREDENTIALS_FILE_NAME);
    }

}
