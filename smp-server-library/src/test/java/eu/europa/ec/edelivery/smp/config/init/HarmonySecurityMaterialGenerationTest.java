package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import javax.security.auth.x500.X500Principal;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HarmonySecurityMaterialGenerationTest {

    private static final String SIGNING_SUBJECT = "CN=unit-signing,O=Harmony";
    private static final String SIGNING_ALIAS = "unit-signing-alias";

    @TempDir
    Path securityFolder;

    /** A medium the operator owns, outside the directory the platform manages. */
    @TempDir
    Path outsideFolder;

    private final EntityManager entityManager = mock(EntityManager.class);
    private final EntityManagerFactory entityManagerFactory = mock(EntityManagerFactory.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final SMPEnvironmentProperties environmentProperties = mock(SMPEnvironmentProperties.class);
    private final Map<String, DBConfiguration> committedRows = new LinkedHashMap<>();
    private final Map<String, String> environmentFeeds = new LinkedHashMap<>();
    private final Map<String, String> nativeFeeds = new LinkedHashMap<>();
    private final Map<String, String> environmentVariables = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        // the signing identity the generated keystore takes, as the resolved environment carries it
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_CERT_DN_VARIABLE, SIGNING_SUBJECT);
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_KEY_ALIAS_VARIABLE, SIGNING_ALIAS);
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_CERT_PATH_VARIABLE,
                securityFolder.resolve("certs").resolve("identity-" + SIGNING_ALIAS + ".cer").toString());
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
    }

    @AfterEach
    void releaseTheBoundEntityManager() {
        TransactionSynchronizationManager.unbindResource(entityManagerFactory);
    }

    @Test
    void theGenerationWritesTheStoresTheEncryptedRowsAndTheCredentialsFile() throws IOException {
        generate();

        assertTrue(Files.exists(keystoreFile()));
        assertTrue(Files.exists(truststoreFile()));
        assertEquals(ENCRYPTION_FILENAME.getDefValue(), HarmonySecurityMaterialFixture.storedValue(committedRows, ENCRYPTION_FILENAME));

        // the passwords rest only as encrypted rows: no cleartext twin row is ever written, under
        // the names the retired backup properties used
        assertNull(committedRows.get("smp.keystore.password.decrypted"));
        assertNull(committedRows.get("smp.truststore.password.decrypted"));
        String keystorePassword = decryptedRow(KEYSTORE_PASSWORD);
        String truststorePassword = decryptedRow(TRUSTSTORE_PASSWORD);

        // the credentials file is the only place a generated password can be read from
        String delivered = Files.readString(credentialsFile(), StandardCharsets.UTF_8);
        assertTrue(delivered.startsWith("Harmony SMP initial identity store credentials"));
        assertTrue(delivered.contains("Keystore password: " + keystorePassword));
        assertTrue(delivered.contains("Truststore password: " + truststorePassword));
        if (credentialsFile().getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    Files.getPosixFilePermissions(credentialsFile()));
        }
    }

    /**
     * The signing identity of the store the platform generates comes from the resolved environment,
     * and it is the whole point of the material: a peer trusts what this subject names.
     */
    @Test
    void theGeneratedKeystoreHoldsOneSigningEntryUnderTheAliasAndSubjectTheEnvironmentNames() throws Exception {
        generate();

        KeyStore keystore = KeyStore.getInstance(KEYSTORE_TYPE.getDefValue());
        try (InputStream stored = Files.newInputStream(keystoreFile())) {
            keystore.load(stored, decryptedRow(KEYSTORE_PASSWORD).toCharArray());
        }
        assertEquals(List.of(SIGNING_ALIAS), Collections.list(keystore.aliases()));
        X509Certificate certificate = (X509Certificate) keystore.getCertificate(SIGNING_ALIAS);
        assertEquals(new X500Principal(SIGNING_SUBJECT), certificate.getSubjectX500Principal());
        assertNull(certificate.getExtendedKeyUsage());
    }

    @Test
    void aBlankSubjectRefusesBeforeAnythingIsGenerated() {
        // the subject is an operator input with a catalog default, so a blank value can only mean
        // the resolution did not reach this process: material under a placeholder subject names
        // nobody
        environmentVariables.remove(HarmonySecurityMaterialProvisioner.IDENTITY_CERT_DN_VARIABLE);

        RuntimeException refusal = assertThrows(RuntimeException.class, this::generate);

        assertTrue(refusal.getMessage().contains(
                HarmonySecurityMaterialProvisioner.IDENTITY_CERT_DN_VARIABLE));
        assertFalse(Files.exists(keystoreFile()), "the refusal leaves no keystore behind");
    }

    @Test
    void theIdentityCertificateIsExportedByTheGeneration() throws Exception {
        generate();

        KeyStore keystore = KeyStore.getInstance(KEYSTORE_TYPE.getDefValue());
        try (InputStream stored = Files.newInputStream(keystoreFile())) {
            keystore.load(stored, decryptedRow(KEYSTORE_PASSWORD).toCharArray());
        }
        Path published = Path.of(environmentVariables.get(
                HarmonySecurityMaterialProvisioner.IDENTITY_CERT_PATH_VARIABLE));
        assertArrayEquals(keystore.getCertificate(SIGNING_ALIAS).getEncoded(), Files.readAllBytes(published));
    }

    @Test
    void anOperatorPresetPasswordIsNeverEchoedToDisk() {
        // a password the operator already has is not delivered back to them, and it arrives through
        // the curated channel as the cleartext the bootstrap publishes
        environmentFeeds.put(KEYSTORE_PASSWORD.getProperty(), "operator-keystore-password");
        environmentFeeds.put(TRUSTSTORE_PASSWORD.getProperty(), "operator-truststore-password");

        generate();

        assertFalse(Files.exists(credentialsFile()));
        assertEquals("operator-keystore-password", decryptedRow(KEYSTORE_PASSWORD));
        assertEquals("operator-truststore-password", decryptedRow(TRUSTSTORE_PASSWORD));
    }

    /**
     * An empty preset is a value the operator supplied and never the absence that permits a
     * generated password: it refuses the creation and nothing stands in for it. The enum's own
     * factory default is the empty string, so the selection runs without that floor, or every unset
     * password would read as an empty preset. The curated channel delivers the value inside its
     * secret envelope, so what is judged is the content the envelope carries.
     */
    @Test
    void anEmptyPresetRefusesCreationWithoutAGeneratedPasswordStandingIn() throws IOException {
        environmentFeeds.put(KEYSTORE_PASSWORD.getProperty(), "");

        RuntimeException refusal = assertThrows(RuntimeException.class, this::generate);

        assertTrue(refusal.getMessage().contains("is empty"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(KEYSTORE_PASSWORD.getProperty()));
        assertFalse(Files.exists(keystoreFile()), "the refusal leaves no store behind");
        assertFalse(Files.exists(truststoreFile()), "the refusal comes before any store is built");
        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()));
        assertFalse(Files.exists(credentialsFile()), "no password was generated in its place");
    }

    /**
     * The printable-ASCII rule for new store material reaches the identity material too: a preset
     * the store builder could not use, or could only use in one format, refuses by name instead of
     * failing inside the builder.
     */
    @Test
    void aNonAsciiPresetPasswordRefusesNamingTheRuleAndTheVariable() {
        environmentFeeds.put(KEYSTORE_PASSWORD.getProperty(), "Ä1aöπ€üñ-Στλς");

        RuntimeException refusal = assertThrows(RuntimeException.class, this::generate);

        assertTrue(refusal.getMessage().contains("printable ASCII"));
        assertTrue(refusal.getMessage().contains(KEYSTORE_PASSWORD.getProperty()));
        assertFalse(Files.exists(securityFolder.resolve("smp-keystore.p12")),
                "the refusal leaves no store behind");
    }

    @Test
    void nativeCiphertextWithANonAsciiPasswordRefusesBeforeStoreCreation() throws Exception {
        Path keyFile = securityFolder.resolve(ENCRYPTION_FILENAME.getDefValue());
        SecurityUtils.generatePrivateSymmetricKey(keyFile.toFile(), true);
        SecurityUtils.Secret secret = SecurityUtils.readSecret(keyFile.toFile());
        nativeFeeds.put("SMP_KEYSTORE_PASSWORD", SecurityUtils.encryptStringToBase64(secret, "contraseña"));
        environmentFeeds.put(KEYSTORE_TYPE.getProperty(), "JKS");

        RuntimeException refusal = assertThrows(RuntimeException.class, this::generate);

        assertTrue(refusal.getMessage().contains("printable ASCII"), refusal.getMessage());
        assertFalse(Files.exists(keystoreFile()));
        assertFalse(Files.exists(truststoreFile()));
        assertFalse(Files.exists(credentialsFile()));
        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()));
        assertNull(committedRows.get(TRUSTSTORE_PASSWORD.getProperty()));
    }

    @Test
    void permittedNativeCiphertextKeepsItsRepresentationAndOpensTheGeneratedStore() throws Exception {
        Path keyFile = securityFolder.resolve(ENCRYPTION_FILENAME.getDefValue());
        SecurityUtils.generatePrivateSymmetricKey(keyFile.toFile(), true);
        SecurityUtils.Secret secret = SecurityUtils.readSecret(keyFile.toFile());
        String password = "native-permitted-password";
        String ciphertext = SecurityUtils.encryptStringToBase64(secret, password);
        nativeFeeds.put("SMP_KEYSTORE_PASSWORD", ciphertext);

        generate();

        assertEquals(ciphertext, HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_PASSWORD));
        KeyStore store = KeyStore.getInstance(KEYSTORE_TYPE.getDefValue());
        try (InputStream input = Files.newInputStream(keystoreFile())) {
            store.load(input, password.toCharArray());
        }
        assertNotNull(store.getKey(SIGNING_ALIAS, password.toCharArray()));
    }

    @Test
    void aStaleCredentialsFileIsReplacedByTheOneThisGenerationDelivers() throws IOException {
        // the residue of a generation that failed after delivering: it is replaced atomically, so
        // an operator never reads a password that opens nothing
        Files.createDirectories(credentialsFile().getParent());
        Files.writeString(credentialsFile(), "Keystore password: from-a-generation-that-never-finished\n");

        generate();

        String delivered = Files.readString(credentialsFile(), StandardCharsets.UTF_8);
        assertFalse(delivered.contains("from-a-generation-that-never-finished"));
        assertTrue(delivered.contains("Keystore password: " + decryptedRow(KEYSTORE_PASSWORD)));
    }

    @Test
    void aDeliveryThatFailsAbortsWhileTheInstallIsStillClean() throws IOException {
        assumeTrue(securityFolder.getFileSystem().supportedFileAttributeViews().contains("posix"));
        // the shape of a credentials directory the service user cannot write to
        Files.setPosixFilePermissions(Files.createDirectory(credentialsFile().getParent()),
                Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));

        assertThrows(RuntimeException.class, this::generate);

        // nothing to unwind: no store file was written and no password row was recorded, so the
        // next start generates cleanly instead of refusing a half state
        assertFalse(Files.exists(keystoreFile()));
        assertFalse(Files.exists(truststoreFile()));
        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()));
        assertNull(committedRows.get(TRUSTSTORE_PASSWORD.getProperty()));
    }

    @Test
    void aFailureAfterAStoreFileExistsRemovesWhatThisPassWrote() {
        // the truststore is built first, so a keystore that cannot be built leaves one store file
        // behind: it is removed, and the next start finds a clean installation. The failed write
        // unit rolls back, which the store behind the mock models by forgetting the rows it merged
        environmentFeeds.put(KEYSTORE_TYPE.getProperty(), "NOT_A_KEYSTORE_TYPE");
        List<String> rowsBeforeTheWrite = List.copyOf(committedRows.keySet());
        doAnswer(rollback -> {
            committedRows.keySet().retainAll(rowsBeforeTheWrite);
            return null;
        }).when(transactionManager).rollback(any());

        assertThrows(RuntimeException.class, this::generate);

        assertFalse(Files.exists(keystoreFile()));
        assertFalse(Files.exists(truststoreFile()));
    }

    @Test
    void theStoreFileNameFollowsTheOperatorEnvironmentFeed() {
        environmentFeeds.put(KEYSTORE_FILENAME.getProperty(), "operator-keystore.p12");

        generate();

        assertTrue(Files.exists(securityFolder.resolve("operator-keystore.p12")));
        assertEquals("operator-keystore.p12", HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_FILENAME));
    }

    @Test
    void theStoreIsGeneratedAtAnAbsoluteOperatorPathAndItsRowHoldsIt() {
        // the platform builds the store where the operator asked for it, on a medium of their own,
        // and the row keeps that path because nothing under the security folder names it
        Path operatorStore = outsideFolder.resolve("operator-keystore.p12");
        environmentFeeds.put(KEYSTORE_FILENAME.getProperty(), operatorStore.toString());

        generate();

        assertTrue(Files.exists(operatorStore));
        assertFalse(Files.exists(securityFolder.resolve("operator-keystore.p12")));
        assertEquals(operatorStore.toString(), HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_FILENAME));
    }

    @Test
    void aStorePasswordOnItsWayToTheStoreNeverRendersItsValue() {
        // the record travels through the generation with a password nothing has encrypted yet, so
        // its representation is what any log line that prints it would carry
        String rendered = new HarmonySecurityMaterialProvisioner.StoreToken("encrypted-form", "the-generated-password")
                .toString();

        assertFalse(rendered.contains("the-generated-password"));
        assertFalse(rendered.contains("encrypted-form"));
    }

    /**
     * The commit is part of the write it completes: rows that cannot reach the database mean the
     * generation did not happen, and a store file left behind would read as an operator's half
     * reset on the next start. What decides is what the database holds after the failure, re-read
     * in a unit of its own, never the failure's shape alone.
     */
    @Test
    void aCommitFailureWhoseRowsAreNotDurableLeavesNoStoreFileBehind() {
        // the read unit that decides under the lock commits first, and the write unit that
        // provisions commits second: only the second one fails here, or nothing would have been
        // built and the assertion below would hold for the wrong reason. The failed commit rolled
        // its rows back, which the store behind the mock models by forgetting them
        List<String> rowsBeforeTheWrite = List.copyOf(committedRows.keySet());
        doNothing().doAnswer(commit -> {
            committedRows.keySet().retainAll(rowsBeforeTheWrite);
            throw new TransactionSystemException("the connection was lost at commit");
        }).doNothing().when(transactionManager).commit(any());

        assertThrows(TransactionSystemException.class, this::generate);

        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()), "the rolled back rows are gone");
        assertFalse(Files.exists(keystoreFile()));
        assertFalse(Files.exists(truststoreFile()));
    }

    @Test
    void aCommitWhoseAnswerWasLostKeepsTheStoresWhoseRowsAreDurable() {
        // the database completed the commit and the answer never came back: the rows are there, so
        // the files they record must stay, or the next start would read a committed row with a
        // missing file as lost state. The re-read that follows commits like any read unit
        doNothing().doThrow(new TransactionSystemException("the connection was lost after the commit"))
                .doNothing().when(transactionManager).commit(any());

        assertThrows(TransactionSystemException.class, this::generate);

        assertNotNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()),
                "the provisioning must have run, or this test would prove nothing about its compensation");
        assertTrue(Files.exists(keystoreFile()), "a store whose row is durable keeps its file");
        assertTrue(Files.exists(truststoreFile()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailedRereadAfterAFailedWriteDeletesNothing() {
        // an unverifiable durable result authorizes no deletion: the files stay for the operator
        doNothing().doAnswer(commit -> {
            TypedQuery<DBConfiguration> unreadable = mock(TypedQuery.class);
            when(unreadable.getResultList()).thenThrow(new IllegalStateException("the database is gone"));
            when(entityManager.createNamedQuery("DBConfiguration.getAll", DBConfiguration.class))
                    .thenReturn(unreadable);
            throw new TransactionSystemException("the connection was lost at commit");
        }).when(transactionManager).commit(any());

        assertThrows(TransactionSystemException.class, this::generate);

        assertTrue(Files.exists(keystoreFile()), "nothing is deleted on a re-read that failed");
        assertTrue(Files.exists(truststoreFile()));
    }

    @Test
    void theRowsAreCommittedWhileTheLockIsStillHeld() {
        // A node waiting its turn opens its own transaction the moment the lock releases: with the
        // rows still uncommitted it would find stores without rows and read a finished generation
        // as an interrupted one.
        List<Boolean> lockHeldAtCommit = new ArrayList<>();
        doAnswer(commit -> lockHeldAtCommit.add(Files.isDirectory(lockDirectory())))
                .when(transactionManager).commit(any());

        generate();

        // both units of the arbitration, the re-decision and the provisioning, commit under the
        // lock
        assertEquals(List.of(true, true), lockHeldAtCommit);
        assertFalse(Files.exists(lockDirectory()));
    }

    private Path lockDirectory() {
        return securityFolder.resolve(HarmonyGenerationLock.LOCK_DIRECTORY_NAME);
    }

    private void generate() {
        new HarmonySecurityMaterialProvisioner(securityFolder.toFile(), environmentProperties,
                HarmonySecurityMaterialFixture.provenance(environmentFeeds, nativeFeeds),
                new HarmonyBootTransactions(transactionManager, entityManagerFactory),
                environmentVariables::get)
                .provision(new Properties());
    }

    private String decryptedRow(SMPPropertyEnum property) {
        SecurityUtils.Secret secret = SecurityUtils.readSecret(
                securityFolder.resolve(ENCRYPTION_FILENAME.getDefValue()).toFile());
        return SecurityUtils.decryptBase64ToString(secret, HarmonySecurityMaterialFixture.storedValue(committedRows, property));
    }

    private Path keystoreFile() {
        return securityFolder.resolve(KEYSTORE_FILENAME.getDefValue());
    }

    private Path truststoreFile() {
        return securityFolder.resolve(TRUSTSTORE_FILENAME.getDefValue());
    }

    private Path credentialsFile() {
        return securityFolder.resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(HarmonySecurityMaterialProvisioner.CREDENTIALS_FILE_NAME);
    }
}
