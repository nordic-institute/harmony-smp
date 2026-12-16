package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyBootProvenanceFixture.captureBootProvenance;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConfigurationDaoFirstLoadTest {

    private static final String PROPERTY = "smp.test.prop";

    /** A dao whose rebuild body is under the test's control, standing in for the real one. */
    static class TestDao extends ConfigurationDao {

        private final Runnable rebuild;
        final AtomicInteger lastUpdateQueries = new AtomicInteger();

        TestDao(EntityManager entityManager, EntityManagerFactory entityManagerFactory,
                PlatformTransactionManager transactionManager, Runnable rebuild) {
            super(null, null, entityManagerFactory, transactionManager);
            this.memEManager = entityManager;
            this.rebuild = rebuild;
        }

        @Override
        protected void reloadPropertiesFromDatabasePrivate() {
            rebuild.run();
        }

        /** The real rebuild, for a case whose subject is the value the boot resolves. */
        void rebuildFromTheDatabase() {
            super.reloadPropertiesFromDatabasePrivate();
        }

        @Override
        public OffsetDateTime getLastUpdate() {
            lastUpdateQueries.incrementAndGet();
            return null;
        }
    }

    private static final String STORE_PASSWORD = "staged-store-password";

    @TempDir
    Path securityFolder;

    /** A medium the operator owns, outside the directory the platform manages. */
    @TempDir
    Path outsideFolder;

    /** The stored configuration the staged install carries, which a case may add its own row to. */
    private final List<DBConfiguration> storedRows = new ArrayList<>();

    private final EntityManager entityManager = mock(EntityManager.class);
    private final EntityManagerFactory entityManagerFactory = mock(EntityManagerFactory.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private HarmonyProvenance publishedBeforeTest;
    private String securityFolderBeforeTest;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void stageAProvisionedInstall() throws Exception {
        publishedBeforeTest = captureBootProvenance();
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
        // the pass reads the pre-context snapshot: an empty one shadows nothing
        HarmonyProvenance.publishBootProvenance(new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of()));
        securityFolderBeforeTest = System.getProperty(SMPEnvPropertyEnum.SECURITY_FOLDER.getProperty());
        System.setProperty(SMPEnvPropertyEnum.SECURITY_FOLDER.getProperty(), securityFolder.toString());

        TypedQuery<String> names = mock(TypedQuery.class);
        when(entityManager.createNamedQuery("DBConfiguration.getAllPropertyNames", String.class)).thenReturn(names);
        when(names.getResultList()).thenReturn(List.of());
        // the security half of a provisioned install, real because the provisioning step of the pass
        // proves on every boot that each store opens under the password its row holds
        Path encryptionKey = securityFolder.resolve(ENCRYPTION_FILENAME.getDefValue());
        SecurityUtils.generatePrivateSymmetricKey(encryptionKey.toFile(), true);
        SecurityUtils.Secret secret = SecurityUtils.readSecret(encryptionKey.toFile());
        stageStoreFile(KEYSTORE_FILENAME.getDefValue(), STORE_PASSWORD);
        stageStoreFile(TRUSTSTORE_FILENAME.getDefValue(), STORE_PASSWORD);
        String storeToken = SecurityUtils.encryptStringToBase64(secret, STORE_PASSWORD);
        storedRows.add(row(ENCRYPTION_FILENAME.getProperty(), ENCRYPTION_FILENAME.getDefValue()));
        storedRows.add(row(KEYSTORE_PASSWORD.getProperty(), storeToken));
        storedRows.add(row(TRUSTSTORE_PASSWORD.getProperty(), storeToken));
        TypedQuery<DBConfiguration> rows = mock(TypedQuery.class);
        when(entityManager.createNamedQuery("DBConfiguration.getAll", DBConfiguration.class)).thenReturn(rows);
        when(rows.getResultList()).thenReturn(storedRows);

        stageAnInstallationThatAlreadyHasItsAdministrator();
    }

    /** An empty store of the platform's own format, keyed under the password its row will hold. */
    private void stageStoreFile(String fileName, String password) throws Exception {
        stageStoreFileAt(securityFolder.resolve(fileName), password);
    }

    /** The same store, at the path the operator named for it. */
    private void stageStoreFileAt(Path target, String password) throws Exception {
        KeyStore store = KeyStore.getInstance(KEYSTORE_TYPE.getDefValue());
        store.load(null, null);
        try (OutputStream storeStream = Files.newOutputStream(target)) {
            store.store(storeStream, password.toCharArray());
        }
    }

    /**
     * The administrator step of the pass, on an installation that already has one: it runs in a
     * transaction of its own, takes the cross-node lock, finds the administrator and writes
     * nothing, so the funnel this test exercises is the only moving part.
     */
    @SuppressWarnings("unchecked")
    private void stageAnInstallationThatAlreadyHasItsAdministrator() {
        Query lock = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenReturn(lock);
        when(lock.setParameter(anyString(), any())).thenReturn(lock);
        when(lock.getResultList()).thenReturn(List.of("initial-admin-account"));

        DBUser administrator = new DBUser();
        administrator.setActive(true);
        TypedQuery<DBUser> administrators = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class))
                .thenReturn(administrators);
        when(administrators.setParameter(anyString(), any())).thenReturn(administrators);
        when(administrators.getResultList()).thenReturn(List.of(administrator));
    }

    /**
     * Runs a body with the mocked entity manager bound to the calling thread, which is what a unit
     * of the boot pass receives from the transaction it opens. The binding is per thread, so a
     * thread that can run the pass carries its own.
     */
    private void withBoundEntityManager(Runnable body) {
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));
        try {
            body.run();
        } finally {
            TransactionSynchronizationManager.unbindResource(entityManagerFactory);
        }
    }

    @AfterEach
    void restoreTheJvm() {
        TransactionSynchronizationManager.unbindResource(entityManagerFactory);
        HarmonyProvenance.publishBootProvenance(publishedBeforeTest);
        if (securityFolderBeforeTest == null) {
            System.clearProperty(SMPEnvPropertyEnum.SECURITY_FOLDER.getProperty());
            return;
        }
        System.setProperty(SMPEnvPropertyEnum.SECURITY_FOLDER.getProperty(), securityFolderBeforeTest);
    }

    @Test
    @Timeout(30)
    void aFailedFirstBuildFailsTheInitializationAndPublishesNoSnapshot() {
        // the initialization is the one caller: its failure propagates as itself, so the context
        // aborts instead of serving a snapshot nobody built
        IllegalStateException rebuildFailure = new IllegalStateException("the store is unreadable");
        TestDao dao = new TestDao(entityManager, entityManagerFactory, transactionManager, () -> {
            throw rebuildFailure;
        });

        IllegalStateException seen = assertThrows(IllegalStateException.class, dao::prepareConfiguration);

        assertSame(rebuildFailure, seen);
        assertFalse(dao.initialized, "a failed boot publishes nothing");
    }

    @Test
    @Timeout(30)
    void theInitializationBuildsTheSnapshotOnceAndEveryReadRidesIt() {
        AtomicInteger rebuilds = new AtomicInteger();
        AtomicReference<TestDao> dao = new AtomicReference<>();
        dao.set(new TestDao(entityManager, entityManagerFactory, transactionManager, () -> {
            rebuilds.incrementAndGet();
            publish(dao.get());
        }));

        dao.get().prepareConfiguration();

        assertEquals("RESOLVED", dao.get().getCachedProperty(PROPERTY, "DEFAULT"));
        assertEquals("RESOLVED", dao.get().getCachedProperty(PROPERTY, "DEFAULT"));
        assertEquals(1, rebuilds.get(), "a read never runs the boot again");
        assertTrue(dao.get().initialized);
    }

    @Test
    @Timeout(30)
    void aStoreRowHoldingAnAbsolutePathIsOpenedThere() throws Exception {
        // the row is the only thing that says where this store lives, and the file exists nowhere
        // else: a boot composing that value under the security folder refuses instead of opening it
        Path operatorStore = outsideFolder.resolve(KEYSTORE_FILENAME.getDefValue());
        stageStoreFileAt(operatorStore, STORE_PASSWORD);
        Files.delete(securityFolder.resolve(KEYSTORE_FILENAME.getDefValue()));
        storedRows.add(row(KEYSTORE_FILENAME.getProperty(), operatorStore.toString()));
        AtomicReference<TestDao> dao = new AtomicReference<>();
        dao.set(new TestDao(entityManager, entityManagerFactory, transactionManager,
                () -> dao.get().rebuildFromTheDatabase()));

        dao.get().prepareConfiguration();

        assertEquals(operatorStore.toFile(), dao.get().getPropertyValue(KEYSTORE_FILENAME));
    }

    private static void publish(ConfigurationDao dao) {
        Properties resolved = new Properties();
        resolved.setProperty(PROPERTY, "RESOLVED");
        dao.cachedProperties = resolved;
        dao.initialized = true;
    }

    private static DBConfiguration row(String property, String value) {
        DBConfiguration configuration = new DBConfiguration();
        configuration.setProperty(property);
        configuration.setValue(value);
        configuration.setCreatedOn(OffsetDateTime.now());
        configuration.setLastUpdatedOn(configuration.getCreatedOn());
        return configuration;
    }
}
