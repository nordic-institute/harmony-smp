package eu.europa.ec.edelivery.smp.config.init;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner.ManagedStore;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.security.material.HarmonyCertificateGenerator;
import eu.europa.ec.edelivery.smp.security.material.HarmonyStoreFile;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Base64;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class HarmonySecurityMaterialProvisionerTest {

    // the names the generation itself resolves, so a regenerating test writes over the same files
    private static final String KEY_FILE_NAME = ENCRYPTION_FILENAME.getDefValue();
    private static final String KEYSTORE_FILE_NAME = KEYSTORE_FILENAME.getDefValue();
    private static final String TRUSTSTORE_FILE_NAME = TRUSTSTORE_FILENAME.getDefValue();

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
    private final Map<String, DBConfiguration> committedRows = new ConcurrentHashMap<>();
    private final Map<String, String> environmentFeeds = new LinkedHashMap<>();
    private final Map<String, String> environmentVariables = new ConcurrentHashMap<>();
    private final Properties databaseRows = new Properties();

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        bindEntityManager();
        // the resolved environment a served installation runs with: the signing identity of a store
        // the platform generates, and where its public half is published
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_CERT_DN_VARIABLE, SIGNING_SUBJECT);
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_KEY_ALIAS_VARIABLE, SIGNING_ALIAS);
        environmentVariables.put(HarmonySecurityMaterialProvisioner.IDENTITY_CERT_PATH_VARIABLE,
                securityFolder.resolve("certs").resolve("identity-" + SIGNING_ALIAS + ".cer").toString());
        // the coordinates alone: they say where the material lives and are no record of a completed
        // provisioning, which is what the custody rows below are
        databaseRows.setProperty(KEYSTORE_FILENAME.getProperty(), KEYSTORE_FILE_NAME);
        databaseRows.setProperty(TRUSTSTORE_FILENAME.getProperty(), TRUSTSTORE_FILE_NAME);
    }

    @AfterEach
    void releaseTheBoundEntityManager() {
        TransactionSynchronizationManager.unbindResource(entityManagerFactory);
    }

    /**
     * Binds the mocked entity manager to the calling thread, which is what a unit of the pass
     * receives from the transaction it opens. The binding is per thread, so a node thread of the
     * race carries its own.
     */
    private void bindEntityManager() {
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
    }

    @Test
    void aProvisionedInstallIsKeptWithoutTakingTheLock() throws IOException {
        // a node joining a provisioned installation never contends with anything, and with no
        // operator password over either store there is nothing to refresh either: no interaction at
        // all
        givenAProvisionedInstall();
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());
        clearInvocations(entityManager);

        provisioner().provision(databaseRows);

        assertNoLockWasTaken();
        verifyNoInteractions(entityManager);
        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()));
    }

    @Test
    void aClaimLeftByAGenerationThatHadCommittedIsRemovedOnTheNextHealthyBoot() throws IOException {
        // a process that died between its commit and its release leaves a fresh claim behind, and
        // the rows and files it committed are what prove no generation is in flight: the next
        // healthy boot removes the claim without contending for anything
        givenAProvisionedInstall();
        givenAClaimNobodyHolds();
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());
        clearInvocations(entityManager);

        provisioner().provision(databaseRows);

        assertLockWasReleased();
        verifyNoInteractions(entityManager);
        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()));
    }

    @Test
    void aClaimWhoseLeaseAPeerHoldsIsLeftToThatPeer() throws Exception {
        // the lease says a node is alive on that claim: a healthy boot that validated its own rows
        // has no business removing what a peer is still finishing
        givenAProvisionedInstall();
        givenAClaimNobodyHolds();
        try (FileChannel peer = FileChannel.open(leaseFile(), StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE);
             FileLock held = peer.lock()) {
            provisioner().provision(databaseRows);

            assertTrue(held.isValid());
            assertTrue(Files.isDirectory(lockDirectory()), "the claim of a live peer is not removed");
        }
    }

    @Test
    void rowsWithoutTheirEncryptionKeyRefuseWithTheRestoreRemediationAndWriteNothing() throws IOException {
        // every stored secret was encrypted under that key and no other key can read them
        givenAProvisionedInstall();
        Files.delete(keyFile());
        clearInvocations(entityManager);

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("Restore the security folder"));
        assertTrue(refusal.getMessage().contains("documented reset"));
        assertFalse(Files.exists(keyFile()), "a refused state is left untouched");
        assertNoLockWasTaken();
        verifyNoInteractions(entityManager);
    }

    @Test
    void anInterruptedRotationsSideFileRefusesNamingTheRerunBeforeTheKeyGate() throws IOException {
        givenAProvisionedInstall();
        Path sideFile = keyFile().resolveSibling(keyFile().getFileName() + ".new");
        Files.writeString(sideFile, "pending-rotation-key");
        byte[] liveBefore = Files.readAllBytes(keyFile());
        byte[] sideBefore = Files.readAllBytes(sideFile);
        clearInvocations(entityManager);

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains(sideFile.toString()));
        assertTrue(refusal.getMessage().contains("harmony-rotate-encryption-key"));
        assertArrayEquals(liveBefore, Files.readAllBytes(keyFile()));
        assertArrayEquals(sideBefore, Files.readAllBytes(sideFile));
        Files.delete(keyFile());
        SMPRuntimeException withoutLiveKey = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));
        assertTrue(withoutLiveKey.getMessage().contains(sideFile.toString()));
        assertTrue(withoutLiveKey.getMessage().contains("harmony-rotate-encryption-key"));
        assertFalse(Files.exists(keyFile()));
        assertArrayEquals(sideBefore, Files.readAllBytes(sideFile));
        assertNoLockWasTaken();
        verifyNoInteractions(entityManager);
    }

    @Test
    void theKeyIsCheckedBeforeTheStoresBecauseItIsTheMorePreciseDiagnosis() throws IOException {
        // with rows present and neither the key nor the stores on disk, the unreadable secrets are
        // the urgent fact: the operator must restore, and the store message would say less
        givenAProvisionedInstall();
        Files.delete(keyFile());
        Files.delete(keystoreFile());
        Files.delete(truststoreFile());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("encryption key"));
    }

    @Test
    void aRecordedStoreWhoseFileIsGoneRefusesNamingThatStoreWithoutTakingTheLock() throws IOException {
        givenAProvisionedInstall();
        Files.delete(truststoreFile());
        clearInvocations(entityManager);

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("a store file is missing"));
        assertTrue(refusal.getMessage().contains("truststore"));
        assertFalse(refusal.getMessage().contains("keystore"), "the store that is there is not named");
        assertNoLockWasTaken();
        verifyNoInteractions(entityManager);
    }

    @Test
    void storeFilesWithoutRowsAndWithoutCrashEvidenceRefuseAndAreNeverOverwritten() throws IOException {
        // this state is indistinguishable from an operator's half reset or a restore still in
        // progress, and both of those must survive untouched
        givenStoreFiles();
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("without their configuration rows"));
        assertTrue(refusal.getMessage().contains("Remove the store files"));
        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()));
        assertLockWasReleased();
    }

    @Test
    void theHalfResetRefusalOffersTheOperatorTheirOwnLaneOut() throws IOException {
        // the state is also what an operator produces by placing their stores and forgetting the
        // passwords, so the refusal says how to make that install legitimate instead of only how to
        // undo it
        givenStoreFiles();
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("If these stores are yours"));
        assertTrue(refusal.getMessage().contains("HARMONY_IDENTITY_KEYSTORE_PASSWORD"));
        assertTrue(refusal.getMessage().contains("validate and adopt them on the next start"));
    }

    @Test
    void storeFilesWithoutRowsBesideAnAbandonedClaimStillRefuseAndAreNeverOverwritten() throws IOException {
        // a generation that crashed and an operator's half reset leave the same files behind, and a
        // claim nobody released says who held the directory, never whose files these are: only the
        // operator can tell, so the files are preserved and the start refuses the same way
        givenStoreFiles();
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAbandonedLock();
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("without their configuration rows"));
        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()));
        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()));
        assertLockWasReleased();
    }

    @Test
    void aStoreAPeerSettledWhileThisNodeWaitedIsValidatedUnderTheLockAndRefusesWhenItsRowDoesNotOpenIt()
            throws Exception {
        // this node's first read saw no row, the peer's committed one is read under the lock, and
        // the password it holds is proved against the file like any provisioned store: a row that
        // does not open the file is the same disagreement whoever wrote it
        givenAProvisionedInstall();
        Properties rowsThisNodeRead = new Properties();
        rowsThisNodeRead.putAll(databaseRows);
        rowsThisNodeRead.remove(KEYSTORE_PASSWORD.getProperty());
        committedRows.get(KEYSTORE_PASSWORD.getProperty())
                .setValue(SecurityUtils.encryptStringToBase64(secret(), "not-the-password-that-opens-it"));

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(rowsThisNodeRead));

        assertTrue(refusal.getMessage().contains("does not open with its stored password"));
        assertLockWasReleased();
    }

    @Test
    void onlyAStoreLeftToArbitrationIsAttributedToAPeerUnderTheLock() throws Exception {
        givenAProvisionedInstall();
        Properties rowsThisNodeRead = new Properties();
        rowsThisNodeRead.putAll(databaseRows);
        rowsThisNodeRead.remove(KEYSTORE_PASSWORD.getProperty());
        givenAnOperatorFeed(KEYSTORE_PASSWORD, decryptedRow(KEYSTORE_PASSWORD));

        Logger logger = (Logger) LoggerFactory.getLogger(HarmonySecurityMaterialProvisioner.class);
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.setLevel(Level.INFO);
        logger.addAppender(log);
        try {
            provisioner().provision(rowsThisNodeRead);

            assertTrue(storeOpens(keystoreFile(), "PKCS12", decryptedRow(KEYSTORE_PASSWORD)));
            assertTrue(storeOpens(truststoreFile(), "PKCS12", decryptedRow(TRUSTSTORE_PASSWORD)));
            assertLockWasReleased();
            assertEquals(List.of("Another node settled the keystore while this one waited"),
                    log.list.stream().filter(event -> event.getLevel() == Level.INFO)
                            .map(ILoggingEvent::getFormattedMessage)
                            .filter(message -> message.startsWith("Another node settled the ")).toList());
        } finally {
            logger.detachAppender(log);
            logger.setLevel(previousLevel);
            log.stop();
        }
    }

    @Test
    void aPayloadWithNeitherAPasswordFeedNorItsOwnRowRefusesBeforePublishingAnything() throws Exception {
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(operatorKeystoreBytes("operator-keystore-password")));

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("The payload HARMONY_IDENTITY_KEYSTORE_B64 delivers the keystore"));
        assertTrue(refusal.getMessage().contains("no password is supplied for it and it has no password row of its own"));
        assertTrue(refusal.getMessage().contains("HARMONY_IDENTITY_KEYSTORE_PASSWORD"));
        assertFalse(refusal.getMessage().contains("Remove the store files"), "no advice to delete while the payload is declared");
        assertFalse(Files.exists(keystoreFile()), "nothing is published");
        assertNoLockWasTaken();
    }

    @Test
    void aPayloadBackedOnlyByItsOwnPasswordRowIsPublishedAndValidatesUnderThatRow() throws Exception {
        // no supplied password at all: the row a previous start recorded is the source that admits
        // the replay, and the store it publishes is then proved to open under that row
        givenAProvisionedInstall();
        byte[] provisionedKeystore = Files.readAllBytes(keystoreFile());
        Files.delete(keystoreFile());
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(provisionedKeystore));

        provisioner().provision(databaseRows);

        assertArrayEquals(provisionedKeystore, Files.readAllBytes(keystoreFile()));
        assertNoLockWasTaken();
    }

    @Test
    void aPayloadWithOnlyTheSiblingStoresRowRefusesAndLeavesTheDestinationAsItIs() throws Exception {
        // the truststore's row is no custody of the keystore: a store is admitted by its own source
        givenAProvisionedInstall();
        byte[] provisionedKeystore = Files.readAllBytes(keystoreFile());
        Files.delete(keystoreFile());
        databaseRows.remove(KEYSTORE_PASSWORD.getProperty());
        committedRows.remove(KEYSTORE_PASSWORD.getProperty());
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(provisionedKeystore));

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("no password is supplied for it and it has no password row of its own"));
        assertFalse(Files.exists(keystoreFile()), "the destination is left as it was");
    }

    @Test
    void aPayloadThatDoesNotDecodeRefusesNamingTheVariableAndLeavesTheStoreAsItIs() throws Exception {
        givenAProvisionedInstall();
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE, "not*base64*at*all");

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("HARMONY_IDENTITY_KEYSTORE_B64"));
        assertTrue(refusal.getMessage().contains("is not valid Base64"));
        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()));
    }

    @Test
    void aPayloadEqualToTheStorePublishesNothingAndADifferentOneReplacesItWhole() throws Exception {
        givenAProvisionedInstall();
        Object fileKeyBefore = Files.readAttributes(keystoreFile(), BasicFileAttributes.class).fileKey();
        // the same bytes, wrapped the way an operator pastes them: whitespace and line breaks are
        // the one freedom the grammar takes
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(Files.readAllBytes(keystoreFile())).replaceAll("(.{40})", "$1\r\n\t "));

        provisioner().provision(databaseRows);

        assertEquals(fileKeyBefore, Files.readAttributes(keystoreFile(), BasicFileAttributes.class).fileKey(),
                "equal bytes leave the file untouched");

        byte[] operatorKeystore = operatorKeystoreBytes("operator-keystore-password");
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(operatorKeystore));
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");

        provisioner().provision(databaseRows);

        assertArrayEquals(operatorKeystore, Files.readAllBytes(keystoreFile()), "different bytes replace the file whole");
        assertEquals("operator-keystore-password", decryptedRow(KEYSTORE_PASSWORD), "the validated store refreshed its row");
    }

    @Test
    void aPayloadWhoseDestinationCannotBeComparedRefusesAndLeavesItAsItIs() throws Exception {
        givenAProvisionedInstall();
        Files.delete(keystoreFile());
        Files.createDirectory(keystoreFile());
        environmentVariables.put(HarmonySecurityMaterialProvisioner.KEYSTORE_PAYLOAD_VARIABLE,
                payloadOf(operatorKeystoreBytes("operator-keystore-password")));

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("could not be compared with the payload"));
        assertTrue(Files.isDirectory(keystoreFile()), "the destination is left as it was");
    }

    @Test
    void anOperatorStoreWithItsPasswordIsAdoptedAndRecordedWithoutBeingRewritten() throws Exception {
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorStore(ManagedStore.KEYSTORE, "PKCS12", "operator-keystore-password");
        givenAnOperatorStore(ManagedStore.TRUSTSTORE, "PKCS12", "operator-truststore-password");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");
        givenAnOperatorPassword(TRUSTSTORE_PASSWORD, "operator-truststore-password");
        byte[] keystoreBefore = Files.readAllBytes(keystoreFile());

        provisioner().provision(databaseRows);

        assertArrayEquals(keystoreBefore, Files.readAllBytes(keystoreFile()),
                "an adopted store is the operator's material and is never rewritten");
        // the rows a generation would have written, so the install converges to the one steady
        // state
        assertEquals("operator-keystore-password", decryptedRow(KEYSTORE_PASSWORD));
        assertEquals("operator-truststore-password", decryptedRow(TRUSTSTORE_PASSWORD));
        assertEquals(KEYSTORE_FILE_NAME, HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_FILENAME));
        assertEquals(KEYSTORE_TYPE.getDefValue(), HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_TYPE));
        assertFalse(Files.exists(credentialsFile()), "an adopted password is already the operator's");
    }

    @Test
    void anOperatorStoreAtAnAbsolutePathOutsideTheSecurityFolderIsAdoptedAndItsRowHoldsThePath() throws Exception {
        // the store the operator placed on a medium of their own is read where they put it, and the
        // row keeps the absolute path because no relative form under the security folder names it
        Path operatorStore = outsideFolder.resolve("operator-keystore.p12");
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorFeed(KEYSTORE_FILENAME, operatorStore.toString());
        givenAnOperatorStoreAt(operatorStore, "PKCS12", "operator-keystore-password");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");
        byte[] keystoreBefore = Files.readAllBytes(operatorStore);

        provisioner().provision(databaseRows);

        assertArrayEquals(keystoreBefore, Files.readAllBytes(operatorStore),
                "an adopted store is the operator's material and is never rewritten");
        assertEquals(operatorStore.toString(), HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_FILENAME));
        assertFalse(Files.exists(keystoreFile()), "nothing is provisioned at the default path");
    }

    @Test
    void anOperatorStoreAtAnAbsolutePathInsideTheSecurityFolderRecordsItsRelativeName() throws Exception {
        // the same store named absolutely inside the folder every node composes: the row holds the
        // relative name, so a peer with its own security folder finds the store under its own root
        Path operatorStore = securityFolder.resolve("operator-keystore.p12");
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorFeed(KEYSTORE_FILENAME, operatorStore.toString());
        givenAnOperatorStoreAt(operatorStore, "PKCS12", "operator-keystore-password");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");

        provisioner().provision(databaseRows);

        assertEquals("operator-keystore.p12", HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_FILENAME));
    }

    @Test
    void aMissingStoreAtAnAbsolutePathRefusesNamingThatPath() {
        // the refusal has to say where the boot looked, and where it looked is the operator's path
        Path operatorStore = outsideFolder.resolve("operator-keystore.p12");
        givenAProvisionedInstall();
        givenAnOperatorFeed(KEYSTORE_FILENAME, operatorStore.toString());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("a store file is missing"));
        assertTrue(refusal.getMessage().contains(operatorStore.toString()));
    }

    @Test
    void anOperatorStoreThePasswordDoesNotOpenRefusesNamingTheVariableAndWritesNothing() throws Exception {
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorStore(ManagedStore.KEYSTORE, "PKCS12", "the-password-that-opens-it");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "not-the-password-that-opens-it");

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("does not open with the operator-provided password"));
        assertTrue(refusal.getMessage().contains("HARMONY_IDENTITY_KEYSTORE_PASSWORD"));
        assertNull(committedRows.get(KEYSTORE_PASSWORD.getProperty()));
        assertLockWasReleased();
    }

    @Test
    void anOperatorStoreIsAdoptedUnderANonAsciiPassword() throws Exception {
        // nothing is created in this lane, so the printable-ASCII rule that guards store creation
        // does not reach it: the store already exists and the password is proved against it
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorFeed(KEYSTORE_TYPE, "JKS");
        givenAnOperatorStore(ManagedStore.KEYSTORE, "JKS", "pässwörd-Στλς");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "pässwörd-Στλς");

        provisioner().provision(databaseRows);

        assertEquals("pässwörd-Στλς", decryptedRow(KEYSTORE_PASSWORD));
        assertEquals("JKS", HarmonySecurityMaterialFixture.storedValue(committedRows, KEYSTORE_TYPE));
    }

    @Test
    void aMixedInstallDeliversOnlyThePasswordItGenerated() throws Exception {
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorStore(ManagedStore.KEYSTORE, "PKCS12", "operator-keystore-password");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");

        provisioner().provision(databaseRows);

        String delivered = Files.readString(credentialsFile(), StandardCharsets.UTF_8);
        assertFalse(delivered.contains("Keystore password"), "the adopted store contributes no entry");
        assertTrue(delivered.contains("Truststore password: " + decryptedRow(TRUSTSTORE_PASSWORD)));
    }

    @Test
    void aStoreLostFromAProvisionedInstallRefusesInsteadOfProvisioningASecondIdentity() throws IOException {
        givenAProvisionedInstall();
        givenTheTruststoreWasLostWithItsRow();

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("custody row and its store file are both missing"));
        assertTrue(refusal.getMessage().contains("truststore"));
        assertNull(committedRows.get(TRUSTSTORE_PASSWORD.getProperty()));
        assertLockWasReleased();
    }

    @Test
    void aLostStoreFileNameRowSendsTheBootToTheFactoryDefaultAndTheRefusalSaysWhereItLooked() throws IOException {
        // the coordinates are ordinary configuration, so losing one degrades through the ladder and
        // surfaces at an existing refusal instead of needing a completeness check of its own
        givenAnOperatorFeed(KEYSTORE_FILENAME, "operator-keystore.p12");
        givenAProvisionedInstall();
        environmentFeeds.remove(KEYSTORE_FILENAME.getProperty());
        databaseRows.remove(KEYSTORE_FILENAME.getProperty());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("a store file is missing"));
        assertTrue(refusal.getMessage().contains(KEYSTORE_FILE_NAME));
    }

    @Test
    void aLostStoreTypeRowFallsToTheFactoryDefaultAndTheStoreStillOpens() throws IOException {
        // losing this coordinate costs nothing when the store already carries the factory type,
        // which is the common case and the reason no completeness machinery guards the coordinates
        givenAProvisionedInstall();
        databaseRows.remove(KEYSTORE_TYPE.getProperty());
        clearInvocations(entityManager);

        provisioner().provision(databaseRows);

        assertNoLockWasTaken();
        verifyNoInteractions(entityManager);
    }

    @Test
    void anUnusableStoreTypeRowRefusesAtTheOpensCheck() throws IOException {
        // the loud arm the coordinates really have: a value naming no keystore type cannot be read
        // back, and the rows and the files are what disagree
        givenAProvisionedInstall();
        databaseRows.setProperty(KEYSTORE_TYPE.getProperty(), "NOT_A_KEYSTORE_TYPE");

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> provisioner().provision(databaseRows));

        assertTrue(refusal.getMessage().contains("The configuration rows and the store files disagree"));
        assertTrue(refusal.getMessage().contains("keystore"));
    }

    @Test
    void aGeneratedStoreOpensUnderThePasswordTheOperatorPreset() throws Exception {
        // the preset-generation cell, where the platform creates the material under a password the
        // operator already has, so nothing is delivered back to them
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");
        givenAnOperatorPassword(TRUSTSTORE_PASSWORD, "operator-truststore-password");

        provisioner().provision(databaseRows);

        assertTrue(storeOpens(keystoreFile(), "PKCS12", "operator-keystore-password"));
        assertEquals("operator-keystore-password", decryptedRow(KEYSTORE_PASSWORD));
        assertFalse(Files.exists(credentialsFile()));
    }

    @Test
    void aReKeyedStoreUnderAnOperatorPasswordRefreshesItsRow() throws Exception {
        // the row is the way back the day the variable goes away, so it follows the re-key instead
        // of going stale and refusing a boot that should work
        givenAProvisionedInstall();
        givenAnOperatorStore(ManagedStore.KEYSTORE, "PKCS12", "the-password-after-the-re-key");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "the-password-after-the-re-key");

        provisioner().provision(databaseRows);

        assertEquals("the-password-after-the-re-key", decryptedRow(KEYSTORE_PASSWORD));
        assertNoLockWasTaken();
    }

    @Test
    void aPeerThatRefreshedFirstMakesTheRefreshANoOp() throws Exception {
        givenAProvisionedInstall();
        givenAnOperatorStore(ManagedStore.KEYSTORE, "PKCS12", "the-password-after-the-re-key");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "the-password-after-the-re-key");
        givenAPeerAlreadyRefreshed(KEYSTORE_PASSWORD, "the-password-after-the-re-key");
        clearInvocations(entityManager);

        provisioner().provision(databaseRows);

        verify(entityManager).find(DBConfiguration.class, KEYSTORE_PASSWORD.getProperty(),
                LockModeType.PESSIMISTIC_WRITE);
        verify(entityManager, never()).merge(any(DBConfiguration.class));
        // the locking find is the only statement this path issues, so it is necessarily the first
        // of the refresh's own transaction: nothing opens a read view before it waits for a peer's
        // write
        verifyNoMoreInteractions(entityManager);
    }

    /**
     * The exported certificate is written by the generation that created the keystore and by
     * nothing else: a later start repairs neither a deleted nor a drifted file, because the file is
     * a convenience of that one generation and no mirror of the keystore.
     */
    @Test
    void aProvisionedInstallDoesNotRepairADeletedExport() throws Exception {
        givenAProvisionedInstall();
        Files.delete(publishedCertificateFile());

        provisioner().provision(databaseRows);

        assertFalse(Files.exists(publishedCertificateFile()), "a deleted export does not come back");
    }

    @Test
    void aProvisionedInstallLeavesADriftedExportAsItIs() throws Exception {
        givenAProvisionedInstall();
        givenAnotherCertificateAtThePublishedPath();
        byte[] drifted = Files.readAllBytes(publishedCertificateFile());

        provisioner().provision(databaseRows);

        assertArrayEquals(drifted, Files.readAllBytes(publishedCertificateFile()));
    }

    @Test
    void anAdoptedKeystoreExportsNothing() throws Exception {
        // the operator's own material carries their signing entry under the alias this installation
        // names, and its public half is theirs to distribute: nothing is exported for a supplied
        // store
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        givenAnOperatorKeystoreHoldingASigningEntry("operator-keystore-password");
        givenAnOperatorPassword(KEYSTORE_PASSWORD, "operator-keystore-password");

        provisioner().provision(databaseRows);

        assertFalse(Files.exists(publishedCertificateFile()), "an adopted keystore has no export");
    }

    @Test
    @Timeout(120)
    void twoNodesRacingOverOneSecurityFolderProduceExactlyOneGeneration() throws Exception {
        // the loser waits for the lock, re-decides against the rows the winner committed, and
        // leaves without touching anything
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        CountDownLatch bothReady = new CountDownLatch(2);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread first = provisioningNode(bothReady, failure);
        Thread second = provisioningNode(bothReady, failure);
        first.start();
        second.start();
        first.join();
        second.join();

        assertNull(failure.get(), "neither node may fail on a clean shared folder");
        assertTrue(Files.exists(keyFile()));
        assertTrue(Files.exists(keystoreFile()));
        assertTrue(Files.exists(truststoreFile()));
        // one generation: the committed passwords open the stores that are on disk, which they
        // could not if a second generation had overwritten either half
        assertTrue(storeOpens(keystoreFile(), "PKCS12", decryptedRow(KEYSTORE_PASSWORD)));
        assertTrue(storeOpens(truststoreFile(), "PKCS12", decryptedRow(TRUSTSTORE_PASSWORD)));
        assertLockWasReleased();
    }

    private Thread provisioningNode(CountDownLatch bothReady, AtomicReference<Throwable> failure) {
        return new Thread(() -> {
            bothReady.countDown();
            bindEntityManager();
            try {
                bothReady.await();
                Properties rowsThisNodeRead = new Properties();
                rowsThisNodeRead.putAll(databaseRows);
                provisioner().provision(rowsThisNodeRead);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure.compareAndSet(null, interrupted);
            } catch (RuntimeException | Error thrown) {
                failure.compareAndSet(null, thrown);
            } finally {
                TransactionSynchronizationManager.unbindResource(entityManagerFactory);
            }
        });
    }

    private HarmonySecurityMaterialProvisioner provisioner() {
        return new HarmonySecurityMaterialProvisioner(securityFolder.toFile(), environmentProperties,
                HarmonySecurityMaterialFixture.provenance(environmentFeeds, Map.of()),
                new HarmonyBootTransactions(transactionManager, entityManagerFactory),
                environmentVariables::get);
    }

    /** A real first provisioning, whose committed rows become the ones the next boot reads. */
    private void givenAProvisionedInstall() {
        HarmonySecurityMaterialFixture.stubStoredRows(entityManager, committedRows);
        provisioner().provision(databaseRows);
        committedRows.forEach((property, row) -> databaseRows.setProperty(property, row.getValue()));
    }

    /** The state a partial restore leaves: this store's custody row and its file both gone. */
    private void givenTheTruststoreWasLostWithItsRow() throws IOException {
        databaseRows.remove(TRUSTSTORE_PASSWORD.getProperty());
        committedRows.remove(TRUSTSTORE_PASSWORD.getProperty());
        Files.delete(truststoreFile());
    }

    /**
     * The bytes of a store the operator built outside this installation, under their own password.
     */
    private static byte[] operatorKeystoreBytes(String password) throws Exception {
        KeyStore operatorStore = KeyStore.getInstance("PKCS12");
        operatorStore.load(null, null);
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        operatorStore.store(content, password.toCharArray());
        return content.toByteArray();
    }

    /** The store as an operator declares it: one Base64 line. */
    private static String payloadOf(byte[] store) {
        return Base64.getEncoder().encodeToString(store);
    }

    /**
     * An operator keystore holding their own signing entry under the alias this installation names.
     */
    private X509Certificate givenAnOperatorKeystoreHoldingASigningEntry(String password) throws Exception {
        KeyPair keyPair = HarmonyCertificateGenerator.generateKeyPair();
        X509Certificate certificate = HarmonyCertificateGenerator.selfSignedCertificate(
                HarmonyCertificateGenerator.CertificateProfile.SIGNING, keyPair,
                "CN=operator-signing,O=Operator", null);
        KeyStore operatorStore = KeyStore.getInstance("PKCS12");
        operatorStore.load(null, null);
        operatorStore.setKeyEntry(SIGNING_ALIAS, keyPair.getPrivate(), password.toCharArray(),
                new Certificate[]{certificate});
        try (OutputStream storeStream = Files.newOutputStream(keystoreFile())) {
            operatorStore.store(storeStream, password.toCharArray());
        }
        return certificate;
    }

    /**
     * A certificate at the export path that the keystore does not hold: a drift no later start
     * repairs.
     */
    private void givenAnotherCertificateAtThePublishedPath() {
        HarmonyStoreFile.writeCertificate(publishedCertificateFile(),
                HarmonyCertificateGenerator.selfSignedCertificate(
                        HarmonyCertificateGenerator.CertificateProfile.SIGNING,
                        HarmonyCertificateGenerator.generateKeyPair(), "CN=drifted,O=Harmony", null));
    }

    /**
     * A store file the operator brought, created outside this installation under their own
     * password.
     */
    private void givenAnOperatorStore(ManagedStore store, String type, String password) throws Exception {
        givenAnOperatorStoreAt(securityFolder.resolve(store == ManagedStore.KEYSTORE
                ? KEYSTORE_FILE_NAME : TRUSTSTORE_FILE_NAME), type, password);
    }

    /** The same store, at the path the operator named for it. */
    private void givenAnOperatorStoreAt(Path target, String type, String password) throws Exception {
        KeyStore operatorStore = KeyStore.getInstance(type);
        operatorStore.load(null, null);
        try (OutputStream storeStream = Files.newOutputStream(target)) {
            operatorStore.store(storeStream, password.toCharArray());
        }
    }

    /** A secret the operator feeds, the cleartext the bootstrap publishes under the carrier. */
    private void givenAnOperatorPassword(SMPPropertyEnum property, String password) {
        environmentFeeds.put(property.getProperty(), password);
    }

    private void givenAnOperatorFeed(SMPPropertyEnum property, String value) {
        environmentFeeds.put(property.getProperty(), value);
    }

    /** The row a peer of the cluster refreshed after this boot took its snapshot. */
    private void givenAPeerAlreadyRefreshed(SMPPropertyEnum property, String password) {
        committedRows.get(property.getProperty())
                .setValue(SecurityUtils.encryptStringToBase64(secret(), password));
    }

    private void givenStoreFiles() throws IOException {
        Files.write(keystoreFile(), new byte[]{1});
        Files.write(truststoreFile(), new byte[]{2});
    }

    /** A generation lock whose holder never released it, old enough to be taken over. */
    private void givenAbandonedLock() throws IOException {
        Path lockDirectory = lockDirectory();
        Files.createDirectory(lockDirectory);
        Files.setLastModifiedTime(lockDirectory, FileTime.from(
                Instant.now().minus(HarmonySecurityMaterialProvisioner.LOCK_STALE_AFTER).minusSeconds(60)));
    }

    /**
     * A fresh generation claim whose lease nobody holds: the residue of a process that died after
     * its commit.
     */
    private void givenAClaimNobodyHolds() throws IOException {
        Files.createDirectory(lockDirectory());
    }

    private Path lockDirectory() {
        return securityFolder.resolve(HarmonyGenerationLock.LOCK_DIRECTORY_NAME);
    }

    private Path leaseFile() {
        return securityFolder.resolve(HarmonyGenerationLock.LEASE_FILE_NAME);
    }

    private static boolean storeOpens(Path storeFile, String type, String password) throws Exception {
        KeyStore store = KeyStore.getInstance(type);
        try (var storeStream = Files.newInputStream(storeFile)) {
            store.load(storeStream, password.toCharArray());
        }
        return true;
    }

    private SecurityUtils.Secret secret() {
        return SecurityUtils.readSecret(keyFile().toFile());
    }

    private String decryptedRow(SMPPropertyEnum property) {
        return SecurityUtils.decryptBase64ToString(secret(), HarmonySecurityMaterialFixture.storedValue(committedRows, property));
    }

    private Path keyFile() {
        return securityFolder.resolve(KEY_FILE_NAME);
    }

    private Path keystoreFile() {
        return securityFolder.resolve(KEYSTORE_FILE_NAME);
    }

    private Path truststoreFile() {
        return securityFolder.resolve(TRUSTSTORE_FILE_NAME);
    }

    private Path credentialsFile() {
        return securityFolder.resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(HarmonySecurityMaterialProvisioner.CREDENTIALS_FILE_NAME);
    }

    private Path publishedCertificateFile() {
        return Path.of(environmentVariables.get(
                HarmonySecurityMaterialProvisioner.IDENTITY_CERT_PATH_VARIABLE));
    }

    private void assertNoLockWasTaken() {
        assertFalse(Files.exists(lockDirectory()),
                "this path must never contend for the generation lock");
    }

    private void assertLockWasReleased() throws IOException {
        assertFalse(Files.exists(lockDirectory()));
        try (var entries = Files.newDirectoryStream(securityFolder,
                HarmonyGenerationLock.STALE_LOCK_PREFIX + "*")) {
            assertFalse(entries.iterator().hasNext(), "the wreckage of a taken-over lock is swept at release");
        }
    }
}
