package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.data.dao.AbstractJunit5BaseDao;
import eu.europa.ec.edelivery.smp.data.dao.HarmonyTestInstallation;
import eu.europa.ec.smp.spi.ExtensionInfo;
import eu.europa.ec.smp.spi.PayloadValidatorSpi;
import eu.europa.ec.smp.spi.resource.ResourceDefinitionSpi;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

@ContextConfiguration(
        classes = {SMPExtensionInitializerArbitrationTest.SlowExtensionConfig.class}
)
class SMPExtensionInitializerArbitrationTest extends AbstractJunit5BaseDao {

    /** How long a node stays inside the walk waiting for its peer to reach it. */
    private static final int PEER_WAIT_MILLISECONDS = 2_000;

    /**
     * Deliberately not a {@code @Configuration}: the service configuration these contexts build on
     * component-scans the whole {@code eu.europa.ec.edelivery.smp} package, test classes included,
     * so an annotated class here would add this extension to every context of the module. Named in
     * this class's {@code @ContextConfiguration} instead, which registers its bean method just as
     * well and only here.
     */
    public static class SlowExtensionConfig {

        @Bean
        SlowExtension slowExtension() {
            return new SlowExtension();
        }
    }

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private SMPExtensionInitializer testInstance;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private SlowExtension slowExtension;

    @Test
    @Timeout(120)
    void twoNodesArrivingTogetherRegisterEachExtensionOnce() throws InterruptedException {
        HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.LOCK_WAIT_MILLISECONDS);
        slowExtension.armForTwoNodes();
        try {
            CountDownLatch bothReady = new CountDownLatch(2);
            AtomicReference<Throwable> failure = new AtomicReference<>();

            Thread firstNode = node(bothReady, failure);
            Thread secondNode = node(bothReady, failure);
            firstNode.start();
            secondNode.start();
            firstNode.join();
            secondNode.join();

            assertNull(failure.get(), "neither node may fail");
            List<String> shipped = shippedExtensionIdentifiers();
            assertFalse(shipped.isEmpty(),
                    "the context must publish an extension, or this case proves nothing");
            List<String> registered = registeredExtensionIdentifiers();
            shipped.forEach(identifier -> assertEquals(1, Collections.frequency(registered, identifier),
                    "two nodes must leave one row per extension, never two: " + identifier));
        } finally {
            HarmonyTestInstallation.setEngineLockTimeout(entityManagerFactory, HarmonyTestInstallation.ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS);
        }
    }

    private Thread node(CountDownLatch bothReady, AtomicReference<Throwable> failure) {
        return new Thread(() -> {
            try {
                bothReady.countDown();
                bothReady.await();
                testInstance.afterPropertiesSet();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure.set(interrupted);
            } catch (RuntimeException nodeFailure) {
                failure.set(nodeFailure);
            }
        });
    }

    private List<String> shippedExtensionIdentifiers() {
        return applicationContext.getBeansOfType(ExtensionInfo.class).values().stream()
                .map(ExtensionInfo::identifier)
                .toList();
    }

    private List<String> registeredExtensionIdentifiers() {
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            List<?> rows = entityManager
                    .createNativeQuery("SELECT IDENTIFIER FROM SMP_EXTENSION")
                    .getResultList();
            return rows.stream().map(String::valueOf).toList();
        } finally {
            entityManager.close();
        }
    }


    /**
     * The extension that gives the two nodes their window. The registration walk asks every
     * extension for its resource types while registering or updating it, so a node passing through
     * here is inside the walk, holding the rows it has written and not yet committed. It stays
     * there until its peer reaches the walk too, or two seconds pass, which widens the tens of
     * milliseconds two nodes of a cluster collide in into a window no run can miss. Disarmed until
     * a case arms it, so the context's own startup registration passes straight through.
     */
    static final class SlowExtension implements ExtensionInfo {

        private volatile CountDownLatch peerReachedTheWalk = new CountDownLatch(0);

        void armForTwoNodes() {
            peerReachedTheWalk = new CountDownLatch(2);
        }

        @Override
        public List<ResourceDefinitionSpi> resourceTypes() {
            CountDownLatch peer = peerReachedTheWalk;
            try {
                peer.countDown();
                peer.await(PEER_WAIT_MILLISECONDS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }

        @Override
        public String identifier() {
            return "harmony-extension-arbitration-case";
        }

        @Override
        public String name() {
            return "Harmony extension arbitration case";
        }

        @Override
        public String description() {
            return "The extension the two nodes of the arbitration case register";
        }

        @Override
        public String version() {
            return "1.0";
        }

        @Override
        public List<PayloadValidatorSpi> payloadValidators() {
            return List.of();
        }
    }
}
