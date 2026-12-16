package eu.europa.ec.edelivery.smp.cluster;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.data.dao.AbstractBaseDao;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicBoolean;

import static eu.europa.ec.edelivery.smp.testutil.HarmonyLogAssertions.assertLogged;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyExclusiveRunTest extends AbstractBaseDao {

    private static final String MARKER_PROPERTY = "harmony.test.exclusive.run.marker";

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private HarmonyExclusiveRun exclusiveRun;
    private ListAppender<ILoggingEvent> emittedLog;

    @BeforeEach
    void captureTheRunLog() {
        exclusiveRun = new HarmonyExclusiveRun(transactionManager, entityManagerFactory);
        emittedLog = new ListAppender<>();
        emittedLog.start();
        runLogger().addAppender(emittedLog);
    }

    @AfterEach
    void releaseTheRunLog() {
        runLogger().detachAppender(emittedLog);
    }

    @Test
    @Timeout(60)
    void theNodeThatTakesTheLockRunsTheWorkAndCommitsWhatItWrote() {
        boolean ran = exclusiveRun.run(HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS, this::writeTheMarker);

        assertTrue(ran, "an uncontended run happens on this node");
        assertNotNull(committedMarker(), "the rows the work wrote commit when the run returns");
    }

    @Test
    @Timeout(120)
    void aPeerHoldingTheLockMakesTheRunSkipWithoutRunningTheWork() {
        AtomicBoolean workRan = new AtomicBoolean();
        EntityManager peer = entityManagerFactory.createEntityManager();
        EntityTransaction held = peer.getTransaction();
        try {
            held.begin();
            HarmonyLockRegistry.tryAcquire(peer, HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS);

            boolean ran = exclusiveRun.run(HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS,
                    () -> workRan.set(true));

            assertFalse(ran, "the node that finds the lock held does not run the pass");
            assertFalse(workRan.get(), "the work of a skipped run never starts");
            assertNull(committedMarker(), "a skipped run writes nothing");
            assertLogged(emittedLog, Level.INFO, "Skipping [" + HarmonyLockRegistry.CREDENTIAL_EXPIRATION_ALERTS
                    + "] on this node: another node holds its lock and is running it");
        } finally {
            if (held.isActive()) {
                held.rollback();
            }
            peer.close();
        }
    }

    @Test
    @Timeout(120)
    void theNextRunHappensOnceThePeerHasCommitted() {
        EntityManager peer = entityManagerFactory.createEntityManager();
        EntityTransaction held = peer.getTransaction();
        try {
            held.begin();
            HarmonyLockRegistry.tryAcquire(peer, HarmonyLockRegistry.SYSTEM_CERTIFICATE_ALERTS);
            held.commit();
        } finally {
            if (held.isActive()) {
                held.rollback();
            }
            peer.close();
        }

        assertTrue(exclusiveRun.run(HarmonyLockRegistry.SYSTEM_CERTIFICATE_ALERTS, this::writeTheMarker),
                "the pass runs on the next node once the peer's transaction ended");
        assertNotNull(committedMarker(), "and that run commits its rows too");
    }

    /** Writes through the transaction the run opened, as a transactional collaborator would. */
    private void writeTheMarker() {
        DBConfiguration marker = new DBConfiguration();
        marker.setProperty(MARKER_PROPERTY);
        marker.setValue(OffsetDateTime.now().toString());
        EntityManagerFactoryUtils.getTransactionalEntityManager(entityManagerFactory).persist(marker);
    }

    private DBConfiguration committedMarker() {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            return entityManager.find(DBConfiguration.class, MARKER_PROPERTY);
        } finally {
            entityManager.close();
        }
    }

    private static Logger runLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyExclusiveRun.class);
    }
}
