package eu.europa.ec.edelivery.smp.services.ui;

import eu.europa.ec.edelivery.smp.config.PropertyUpdateListener;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.data.ui.PropertyRO;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.services.AbstractServiceIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ContextConfiguration;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

@ContextConfiguration(classes = {UIPropertyService.class,
        UIPropertyServiceConcurrentRefreshTest.RefreshParkingListenerHolder.class})
class UIPropertyServiceConcurrentRefreshTest extends AbstractServiceIntegrationTest {

    private static final SMPPropertyEnum EDITED = SMPPropertyEnum.SMP_INSTANCE_NAME;
    private static final SMPPropertyEnum ANOTHER_EDITED = SMPPropertyEnum.HTTP_PROXY_USER;
    /** An integer property, so an unparsable value is refused inside the write and not before it. */
    private static final SMPPropertyEnum REFUSED_INSIDE_THE_WRITE = SMPPropertyEnum.HTTP_PROXY_PORT;

    @Autowired
    private UIPropertyService testInstance;

    @Autowired
    private RefreshParkingListener listener;

    @BeforeEach
    void loadTheStoreBeforeEachCase() {
        // the seeding script runs before every method, so the cached snapshot and the comparison
        // pair the refresh decides on have to be rebuilt from the store this case starts with
        configurationDao.reloadPropertiesFromDatabase();
    }

    @Test
    @Timeout(120)
    void anInsertEditSurvivesARefreshTickThatRunsInsideItsApplyWindow() throws InterruptedException {
        AtomicReference<Throwable> editorFailure = new AtomicReference<>();
        Thread editor = startEditor(editorFailure,
                () -> testInstance.updatePropertyList(List.of(new PropertyRO(EDITED.getProperty(), "written by the console"))));
        try {
            awaitParked(editorFailure);
            configurationDao.refreshProperties();
        } finally {
            listener.release();
        }
        editor.join();
        assertNull(editorFailure.get());

        assertEquals("written by the console", configurationDao.getCachedProperty(EDITED));
        configurationDao.refreshProperties();
        assertEquals("written by the console", configurationDao.getCachedProperty(EDITED));
    }

    @Test
    @Timeout(120)
    void aResetSurvivesARefreshTickThatRunsInsideItsApplyWindow() throws InterruptedException {
        testInstance.updatePropertyList(List.of(new PropertyRO(EDITED.getProperty(), "seeded before the reset")));
        assertEquals("seeded before the reset", configurationDao.getCachedProperty(EDITED));

        AtomicReference<Throwable> editorFailure = new AtomicReference<>();
        Thread editor = startEditor(editorFailure, () -> testInstance.resetProperty(EDITED.getProperty()));
        try {
            awaitParked(editorFailure);
            configurationDao.refreshProperties();
        } finally {
            listener.release();
        }
        editor.join();
        assertNull(editorFailure.get());

        assertEquals(EDITED.getDefValue(), configurationDao.getCachedProperty(EDITED));
        configurationDao.refreshProperties();
        assertEquals(EDITED.getDefValue(), configurationDao.getCachedProperty(EDITED));
    }

    @Test
    @Timeout(120)
    void aBatchWhoseLaterEntryFailsLeavesStoreCacheAndListenersUntouched() {
        int fanOutsBefore = listener.fanOutsSeen();
        String cachedBefore = configurationDao.getCachedProperty(EDITED);

        assertThrows(SMPRuntimeException.class, () -> testInstance.updatePropertyList(List.of(
                new PropertyRO(EDITED.getProperty(), "must not survive"),
                new PropertyRO(REFUSED_INSIDE_THE_WRITE.getProperty(), "not a number"))));

        assertFalse(configurationDao.findConfigurationProperty(EDITED.getProperty()).isPresent());
        assertEquals(cachedBefore, configurationDao.getCachedProperty(EDITED));
        assertEquals(fanOutsBefore, listener.fanOutsSeen());
    }

    @Test
    @Timeout(60)
    void twoConcurrentReloadsBothRebuildAndNeitherIsDiscarded() throws InterruptedException {
        int fanOutsBefore = listener.fanOutsSeen();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch bothReady = new CountDownLatch(2);

        Thread first = writerAndReloader(bothReady, failure, EDITED, "written by the first");
        Thread second = writerAndReloader(bothReady, failure, ANOTHER_EDITED, "written by the second");
        first.start();
        second.start();
        first.join();
        second.join();

        assertNull(failure.get());
        assertEquals(fanOutsBefore + 2, listener.fanOutsSeen(), "no rebuild may be discarded");
        // the rebuild that publishes last opens its reads under the lock, after the other released,
        // so the snapshot it publishes carries both writes
        assertEquals("written by the first", configurationDao.getCachedProperty(EDITED));
        assertEquals("written by the second", configurationDao.getCachedProperty(ANOTHER_EDITED));
        configurationDao.refreshProperties();
        assertEquals("written by the first", configurationDao.getCachedProperty(EDITED));
        assertEquals("written by the second", configurationDao.getCachedProperty(ANOTHER_EDITED));
    }

    private Thread writerAndReloader(CountDownLatch bothReady, AtomicReference<Throwable> failure,
                                     SMPPropertyEnum property, String value) {
        return new Thread(() -> {
            try {
                bothReady.countDown();
                bothReady.await(30, TimeUnit.SECONDS);
                configurationDao.setPropertyToDatabase(property.getProperty(), value);
                configurationDao.reloadPropertiesFromDatabase();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure.set(e);
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        }, "reloader-" + property.getProperty());
    }

    private Thread startEditor(AtomicReference<Throwable> editorFailure, Runnable edit) {
        Thread editor = new Thread(() -> {
            try {
                edit.run();
            } catch (Throwable failure) {
                editorFailure.set(failure);
            }
        }, "console-editor");
        // armed before the thread starts, so the very first fan-out it performs is the one parked
        listener.parkNextFanOutOf(editor);
        editor.start();
        return editor;
    }

    private void awaitParked(AtomicReference<Throwable> editorFailure) throws InterruptedException {
        if (!listener.awaitParked()) {
            Throwable failure = editorFailure.get();
            fail("the editing thread never reached the property update fan-out"
                    + (failure == null ? "" : ", it failed with: " + failure));
        }
    }

    /**
     * Registers the parking listener as a bean of this test's context. Plain class on purpose: an
     * annotated configuration would join every context of the module.
     */
    static class RefreshParkingListenerHolder {
        @Bean
        RefreshParkingListener refreshParkingListener() {
            return new RefreshParkingListener();
        }
    }

    /**
     * Holds one nominated thread inside the property update fan-out and counts every fan-out it
     * sees. The fan-out is the last step of a rebuild, so a thread parked there has published its
     * snapshot and, when it edits, has not yet committed its write: that is the window a refresh
     * tick has to survive.
     */
    static class RefreshParkingListener implements PropertyUpdateListener {

        private volatile Thread threadToPark;
        private volatile CountDownLatch parked = new CountDownLatch(1);
        private volatile CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger fanOutsSeen = new AtomicInteger();

        void parkNextFanOutOf(Thread editor) {
            parked = new CountDownLatch(1);
            released = new CountDownLatch(1);
            threadToPark = editor;
        }

        boolean awaitParked() throws InterruptedException {
            return parked.await(30, TimeUnit.SECONDS);
        }

        void release() {
            released.countDown();
        }

        int fanOutsSeen() {
            return fanOutsSeen.get();
        }

        @Override
        public void updateProperties(Map<SMPPropertyEnum, Object> properties) {
            fanOutsSeen.incrementAndGet();
            if (Thread.currentThread() != threadToPark) {
                return;
            }
            // one park per arming: the tick that follows must pass through untouched
            threadToPark = null;
            parked.countDown();
            try {
                if (!released.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the parked fan-out was never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while parked in the fan-out", e);
            }
        }

        @Override
        public List<SMPPropertyEnum> handledProperties() {
            return List.of(SMPPropertyEnum.SMP_INSTANCE_NAME);
        }
    }
}
