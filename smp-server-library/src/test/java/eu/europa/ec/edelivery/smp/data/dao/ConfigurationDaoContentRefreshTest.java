package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.smp.config.PropertyUpdateListener;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.services.AbstractServiceIntegrationTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ContextConfiguration(classes = ConfigurationDaoContentRefreshTest.ContentRefreshListenersHolder.class)
class ConfigurationDaoContentRefreshTest extends AbstractServiceIntegrationTest {

    private static final SMPPropertyEnum EDITED = SMPPropertyEnum.SMP_INSTANCE_NAME;

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private FailingPropertyListener failingListener;

    @Autowired
    private CountingPropertyListener countingListener;

    @BeforeEach
    void loadTheStoreBeforeEachCase() {
        // the seeding script runs before every method, so the published snapshot and the content it
        // was built from have to be rebuilt from the store this case starts with
        configurationDao.setPropertyToDatabase(EDITED, "written through the dao", null);
        configurationDao.reloadPropertiesFromDatabase();
    }

    @Test
    void aValueChangedWithoutMovingTheWatermarkOrTheCountRebuildsAndFansOut() {
        OffsetDateTime watermarkBefore = configurationDao.getLastUpdate();
        long rowsBefore = storedRowCount();
        int fanOutsBefore = countingListener.fanOutsSeen();

        // a bulk statement bypasses the entity's update hook: the value moves, the timestamp does not
        updateStoredValueInBulk(EDITED.getProperty(), "written behind the entity hooks");
        assertEquals(watermarkBefore, configurationDao.getLastUpdate(), "the premise: the watermark did not move");
        assertEquals(rowsBefore, storedRowCount(), "the premise: the count did not move");

        configurationDao.refreshProperties();

        assertEquals("written behind the entity hooks", configurationDao.getCachedProperty(EDITED));
        assertEquals(fanOutsBefore + 1, countingListener.fanOutsSeen());
    }

    @Test
    void anUnchangedStoreNeitherRebuildsNorFansOut() {
        Properties publishedBefore = configurationDao.cachedProperties;
        int fanOutsBefore = countingListener.fanOutsSeen();

        configurationDao.refreshProperties();
        configurationDao.refreshProperties();

        assertSame(publishedBefore, configurationDao.cachedProperties, "an unchanged store publishes no new snapshot");
        assertEquals(fanOutsBefore, countingListener.fanOutsSeen());
    }

    @Test
    void aThrowingListenerDoesNotStopTheNextOneAndItsFailureIsReportedOnce() {
        configurationDao.setPropertyToDatabase(EDITED, "published despite the failure", null);
        int fanOutsBefore = countingListener.fanOutsSeen();
        int callsBefore = ContentRefreshListenersHolder.CALL_ORDER.size();
        failingListener.failOnTheNextFanOut();

        IllegalStateException reported = assertThrows(IllegalStateException.class,
                configurationDao::reloadPropertiesFromDatabase);

        assertTrue(reported.getMessage().contains("failingPropertyListener"), reported.getMessage());
        assertEquals("published despite the failure", configurationDao.getCachedProperty(EDITED),
                "the snapshot was published before the fan-out");
        assertEquals(fanOutsBefore + 1, countingListener.fanOutsSeen(), "the next listener still receives the update");
        List<String> thisFanOut = ContentRefreshListenersHolder.CALL_ORDER.subList(callsBefore,
                ContentRefreshListenersHolder.CALL_ORDER.size());
        assertTrue(thisFanOut.indexOf("failing") < thisFanOut.indexOf("counting"),
                "the throwing listener ran before the one that must still be reached, got " + thisFanOut);
    }

    private long storedRowCount() {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            return entityManager.createQuery("SELECT count(c) FROM DBConfiguration c", Long.class).getSingleResult();
        } finally {
            entityManager.close();
        }
    }

    /** A JPQL bulk update: it reaches the table without the entity lifecycle, so no timestamp moves. */
    private void updateStoredValueInBulk(String property, String value) {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            entityManager.getTransaction().begin();
            int updated = entityManager.createQuery(
                            "UPDATE DBConfiguration c SET c.value = :value WHERE c.property = :property")
                    .setParameter("value", value)
                    .setParameter("property", property)
                    .executeUpdate();
            entityManager.getTransaction().commit();
            assertEquals(1, updated, "the row to update must exist");
        } finally {
            entityManager.close();
        }
    }

    /**
     * Registers the two listeners as beans of this test's context, the throwing one first so the
     * counting one is the next listener of the same fan-out. Plain class on purpose: an annotated
     * configuration would join every context of the module.
     */
    static class ContentRefreshListenersHolder {

        /** Every listener call of this context, in order, so a case can read the order inside one fan-out. */
        static final List<String> CALL_ORDER = new CopyOnWriteArrayList<>();

        @Bean
        FailingPropertyListener failingPropertyListener() {
            return new FailingPropertyListener();
        }

        @Bean
        CountingPropertyListener countingPropertyListener() {
            return new CountingPropertyListener();
        }
    }

    /** Throws on the one fan-out it is armed for, and passes every other one through untouched. */
    static class FailingPropertyListener implements PropertyUpdateListener {

        private final AtomicBoolean armed = new AtomicBoolean();

        void failOnTheNextFanOut() {
            armed.set(true);
        }

        @Override
        public void updateProperties(Map<SMPPropertyEnum, Object> properties) {
            ContentRefreshListenersHolder.CALL_ORDER.add("failing");
            if (armed.compareAndSet(true, false)) {
                throw new IllegalStateException("this listener was armed to fail");
            }
        }

        @Override
        public List<SMPPropertyEnum> handledProperties() {
            return List.of(EDITED);
        }
    }

    /** Counts the fan-outs it receives. */
    static class CountingPropertyListener implements PropertyUpdateListener {

        private volatile int fanOutsSeen;

        int fanOutsSeen() {
            return fanOutsSeen;
        }

        @Override
        public void updateProperties(Map<SMPPropertyEnum, Object> properties) {
            ContentRefreshListenersHolder.CALL_ORDER.add("counting");
            fanOutsSeen++;
        }

        @Override
        public List<SMPPropertyEnum> handledProperties() {
            return List.of(EDITED);
        }
    }
}
