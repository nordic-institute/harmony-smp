package eu.europa.ec.edelivery.smp.config.init;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.data.dao.AbstractBaseDao;
import eu.europa.ec.edelivery.smp.data.dao.QueryNames;
import eu.europa.ec.edelivery.smp.data.dao.HarmonyTestInstallation;
import eu.europa.ec.edelivery.smp.data.enums.ApplicationRoleType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialTargetType;
import eu.europa.ec.edelivery.smp.data.enums.CredentialType;
import eu.europa.ec.edelivery.smp.data.model.user.DBCredential;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyInitialAdminAccountArbitrationTest extends AbstractBaseDao {

    /**
     * Longer than a node needs to hash a password and insert two rows, so the loser waits it out.
     */
    private static final String ADMINISTRATOR_NAME = "harmony";
    private static final String PRESET_PASSWORD = "installer-collected-password";

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @TempDir
    Path installation;

    private ListAppender<ILoggingEvent> emittedLog;

    @BeforeEach
    void captureTheStepLog() {
        emittedLog = new ListAppender<>();
        emittedLog.start();
        stepLogger().addAppender(emittedLog);
    }

    @AfterEach
    void releaseTheStepLog() {
        stepLogger().detachAppender(emittedLog);
    }

    @Test
    @Timeout(120)
    void twoNodesArrivingTogetherCreateExactlyOneAdministrator() throws InterruptedException {
        HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.LOCK_WAIT_MILLISECONDS);
        try {
            CountDownLatch bothReady = new CountDownLatch(2);
            AtomicReference<Throwable> failure = new AtomicReference<>();

            Thread firstNode = node(bothReady, failure, this::initialAdminAccount);
            Thread secondNode = node(bothReady, failure, this::initialAdminAccount);
            firstNode.start();
            secondNode.start();
            firstNode.join();
            secondNode.join();

            assertNull(failure.get(), "neither node may fail");
            assertEquals(1, administratorCount(), "two nodes must leave one administrator, never two");
            assertNoErrorLogged();
        } finally {
            HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS);
        }
    }

    @Test
    @Timeout(120)
    void twoNodesArrivingTogetherRecoverTheSameAdministratorOnce() throws Exception {
        DBUser retired = seedRetiredAdministrator();
        HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.LOCK_WAIT_MILLISECONDS);
        try {
            CountDownLatch bothReady = new CountDownLatch(2);
            AtomicReference<Throwable> failure = new AtomicReference<>();

            Thread firstNode = node(bothReady, failure, this::nodeWithoutASuppliedPassword);
            Thread secondNode = node(bothReady, failure, this::nodeWithoutASuppliedPassword);
            firstNode.start();
            secondNode.start();
            firstNode.join();
            secondNode.join();

            assertNull(failure.get(), "neither node may fail");
            assertEquals(1, administratorCount(), "the identity is recovered, never joined by a second one");
            assertEquals(retired.getId(), administrator().getId(), "the primary key survives the recovery");
            assertTrue(administrator().isActive(), "the recovered administrator can log in again");
            assertEquals(1, consoleCredentialCount(retired.getId()), "one credential is replaced, never duplicated");
            assertTrue(BCrypt.checkpw(deliveredPassword(), consoleCredentialValue(retired.getId())),
                    "the one delivery on disk is the credential the account ended up holding");
            assertEquals(1, logLinesContaining("Recovered the existing administrator").size(),
                    "the node that arrives second reads the committed state and repeats nothing");
            assertEquals(0, logLinesContaining("Created the initial administrator").size());
            assertNoErrorLogged();
        } finally {
            HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS);
        }
    }

    @Test
    @Timeout(120)
    void aNodeHeldBeforeItsTransactionLeavesThePresetToTheNodeThatDecides() throws Exception {
        writePreset(PRESET_PASSWORD);
        CountDownLatch firstNodeAtItsTransaction = new CountDownLatch(1);
        CountDownLatch secondNodeDone = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        HarmonyInitialAdminAccount heldNode = nodeHeldBeforeItsTransaction(firstNodeAtItsTransaction, secondNodeDone);
        Thread firstNode = new Thread(() -> {
            try {
                heldNode.provision(new Properties());
            } catch (RuntimeException nodeFailure) {
                failure.set(nodeFailure);
            }
        });

        firstNode.start();
        try {
            assertTrue(firstNodeAtItsTransaction.await(60, TimeUnit.SECONDS), "the first node reaches its transaction");
            assertEquals(0, administratorCount(), "the held node has decided nothing yet");
            nodeWithoutASuppliedPassword().provision(new Properties());
            assertEquals(1, administratorCount(), "the second node decides while the first is held");
        } finally {
            secondNodeDone.countDown();
            firstNode.join();
        }

        assertNull(failure.get(), "neither node may fail");
        assertEquals(1, administratorCount(), "two nodes must leave one administrator, never two");
        assertTrue(BCrypt.checkpw(PRESET_PASSWORD, consoleCredentialValue(administrator().getId())),
                "the account holds the password the installer left");
        assertFalse(Files.exists(deliveryFile()), "a password was supplied, so none is generated and delivered");
        assertFalse(Files.exists(presetFile()), "the preset is removed once the account is decided");
        assertNoErrorLogged();
    }

    @Test
    @Timeout(120)
    void aRecoveryAddsOneAuditedRevisionToEveryTableItTouches() {
        DBUser retired = seedRetiredAdministrator();
        long userRevisions = auditedRevisions("SMP_USER_AUD", retired.getId());
        long credentialRevisions = auditedRevisions("SMP_CREDENTIAL_AUD", consoleCredentialId(retired.getId()));
        long alertRevisions = rowCount("SELECT COUNT(*) FROM SMP_PERIODICAL_ALERT_AUD");

        nodeWithoutASuppliedPassword().provision(new Properties());

        assertEquals(userRevisions + 1, auditedRevisions("SMP_USER_AUD", retired.getId()),
                "the recovery is an audited change of the identity, and every earlier revision stays");
        assertEquals(credentialRevisions + 1,
                auditedRevisions("SMP_CREDENTIAL_AUD", consoleCredentialId(retired.getId())),
                "the credential replacement is audited too");
        assertEquals(alertRevisions + 1, rowCount("SELECT COUNT(*) FROM SMP_PERIODICAL_ALERT_AUD"),
                "the expiry alert marker the recovery settles is audited as well");
        assertNoErrorLogged();
    }

    private Thread node(CountDownLatch bothReady, AtomicReference<Throwable> failure,
                        Supplier<HarmonyInitialAdminAccount> node) {
        return new Thread(() -> {
            try {
                bothReady.countDown();
                bothReady.await();
                node.get().provision(new Properties());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure.set(interrupted);
            } catch (RuntimeException nodeFailure) {
                failure.set(nodeFailure);
            }
        });
    }

    private HarmonyInitialAdminAccount initialAdminAccount() {
        return node(Map.of(
                HarmonyInitialAdminAccount.USERNAME_VARIABLE, ADMINISTRATOR_NAME,
                HarmonyInitialAdminAccount.PASSWORD_VARIABLE, "operator-chosen-password"));
    }

    /**
     * A node whose environment carries no password, so it takes the preset when an installer left
     * one and otherwise generates a password and delivers it to the file.
     */
    private HarmonyInitialAdminAccount nodeWithoutASuppliedPassword() {
        return node(Map.of(HarmonyInitialAdminAccount.USERNAME_VARIABLE, ADMINISTRATOR_NAME));
    }

    private HarmonyInitialAdminAccount node(Map<String, String> environment) {
        return new HarmonyInitialAdminAccount(
                new HarmonyBootTransactions(transactionManager, entityManagerFactory), installation.toFile(),
                new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of()),
                environment::get);
    }

    /**
     * A node whose environment carries no password, parked where it opens the transaction of the
     * lock until it is released. Whatever a node does before that transaction, it has done by then.
     */
    private HarmonyInitialAdminAccount nodeHeldBeforeItsTransaction(CountDownLatch reached, CountDownLatch released) {
        PlatformTransactionManager heldTransactionManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                reached.countDown();
                try {
                    released.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
        return new HarmonyInitialAdminAccount(
                new HarmonyBootTransactions(heldTransactionManager, entityManagerFactory), installation.toFile(),
                new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of()),
                Map.of(HarmonyInitialAdminAccount.USERNAME_VARIABLE, ADMINISTRATOR_NAME)::get);
    }

    private void writePreset(String password) throws IOException {
        Files.createDirectories(presetFile().getParent());
        Files.writeString(presetFile(), password, StandardCharsets.UTF_8);
    }

    private Path presetFile() {
        return installation.resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(HarmonyInitialAdminAccount.PRESET_FILE_NAME);
    }

    private Path deliveryFile() {
        return installation.resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(HarmonyInitialAdminAccount.CREDENTIALS_FILE_NAME);
    }

    /**
     * The row an operator reset leaves behind: it still holds the name and can no longer log in.
     */
    private DBUser seedRetiredAdministrator() {
        return inTransaction(entityManager -> {
            DBUser administrator = new DBUser();
            administrator.setUsername(ADMINISTRATOR_NAME);
            administrator.setApplicationRole(ApplicationRoleType.SYSTEM_ADMIN);
            administrator.setActive(false);
            entityManager.persist(administrator);

            OffsetDateTime now = OffsetDateTime.now();
            DBCredential credential = new DBCredential();
            credential.setUser(administrator);
            credential.setName(ADMINISTRATOR_NAME);
            credential.setCredentialType(CredentialType.USERNAME_PASSWORD);
            credential.setCredentialTarget(CredentialTargetType.UI);
            credential.setValue(BCrypt.hashpw("the password the reset retired", BCrypt.gensalt()));
            credential.setChangedOn(now);
            credential.setActiveFrom(now);
            credential.setExpireOn(now.plusDays(1));
            entityManager.persist(credential);
            return administrator;
        });
    }

    private DBUser administrator() {
        return administrators().get(0);
    }

    private List<DBCredential> consoleCredentials(Long userId) {
        return inEntityManager(entityManager -> entityManager
                .createNamedQuery(QueryNames.QUERY_CREDENTIALS_BY_USERID_CREDENTIAL_TYPE_TARGET, DBCredential.class)
                .setParameter(QueryNames.PARAM_USER_ID, userId)
                .setParameter(QueryNames.PARAM_CREDENTIAL_TYPE, CredentialType.USERNAME_PASSWORD)
                .setParameter(QueryNames.PARAM_CREDENTIAL_TARGET, CredentialTargetType.UI)
                .getResultList());
    }

    private int consoleCredentialCount(Long userId) {
        return consoleCredentials(userId).size();
    }

    private Long consoleCredentialId(Long userId) {
        return consoleCredentials(userId).get(0).getId();
    }

    private String consoleCredentialValue(Long userId) {
        return consoleCredentials(userId).get(0).getValue();
    }

    private String deliveredPassword() throws IOException {
        Path delivered = installation.resolve(HarmonyInitialCredentialsFile.CREDENTIALS_DIRECTORY_NAME)
                .resolve(HarmonyInitialAdminAccount.CREDENTIALS_FILE_NAME);
        return Files.readString(delivered, StandardCharsets.UTF_8)
                .replaceAll("(?s).*Password: ", "").strip();
    }

    private long auditedRevisions(String auditTable, Long entityId) {
        return rowCount("SELECT COUNT(*) FROM " + auditTable + " WHERE ID = " + entityId);
    }

    private long rowCount(String query) {
        return inEntityManager(entityManager ->
                ((Number) entityManager.createNativeQuery(query).getSingleResult()).longValue());
    }

    private List<String> logLinesContaining(String fragment) {
        return emittedLog.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.contains(fragment))
                .toList();
    }

    private <T> T inTransaction(Function<EntityManager, T> unit) {
        return inEntityManager(entityManager -> {
            EntityTransaction transaction = entityManager.getTransaction();
            transaction.begin();
            T result = unit.apply(entityManager);
            transaction.commit();
            return result;
        });
    }

    private <T> T inEntityManager(Function<EntityManager, T> unit) {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            return unit.apply(entityManager);
        } finally {
            entityManager.close();
        }
    }

    private long administratorCount() {
        return administrators().size();
    }

    private List<DBUser> administrators() {
        return inEntityManager(entityManager -> entityManager
                .createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class)
                .setParameter(QueryNames.PARAM_USER_APPLICATION_ROLES, List.of(ApplicationRoleType.SYSTEM_ADMIN))
                .getResultList());
    }


    private void assertNoErrorLogged() {
        List<String> errors = emittedLog.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
        assertTrue(errors.isEmpty(), "the node that loses the arbitration is a contemplated case, not a failure: "
                + errors);
    }

    private static Logger stepLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyInitialAdminAccount.class);
    }
}
