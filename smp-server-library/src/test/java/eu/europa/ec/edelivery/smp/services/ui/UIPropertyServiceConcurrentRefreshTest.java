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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertAll;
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

    @Test
    @Timeout(120)
    void fanOutsTakeTurnsAndEachHandsOutWhatIsPublishedAtItsTurn() throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread first = startEditor(failure, () -> edit("written first"));
        Thread second = thread(failure, () -> edit("written second"), "second-console-editor");
        Thread refreshEvent = thread(failure, configurationDao::contextRefreshedEvent, "context-refresh-event");
        Thread third = thread(failure, () -> edit("written third"), "third-console-editor");
        try {
            awaitParked(failure);
            // two edits and a refresh event are owed a fan-out while the first one is held, and
            // both edits are published before it is released
            second.start();
            awaitPublished("written second", failure);
            refreshEvent.start();
            awaitEndedOrWaiting(refreshEvent);
            third.start();
            awaitPublished("written third", failure);
        } finally {
            listener.release();
        }
        first.join();
        second.join();
        refreshEvent.join();
        third.join();
        assertNull(failure.get());

        assertEquals("written third", configurationDao.getCachedProperty(EDITED));
        assertAll(
                () -> assertEquals(
                        List.of("written first", "written third", "written third", "written third"),
                        listener.handed(),
                        "after the held fan-out, every turn must hand out the snapshot published last"),
                () -> assertFalse(listener.sawTwoFanOutsAtOnce(),
                        "two fan-outs may never work inside one listener at once"));
    }

    private void edit(String value) {
        testInstance.updatePropertyList(List.of(new PropertyRO(EDITED.getProperty(), value)));
    }

    private Thread thread(AtomicReference<Throwable> failure, Runnable work, String name) {
        return new Thread(() -> {
            try {
                work.run();
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        }, name);
    }

    /** A publication never waits for a listener, so it is seen while a fan-out is still held. */
    private void awaitPublished(String value, AtomicReference<Throwable> failure) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!value.equals(configurationDao.getCachedProperty(EDITED))) {
            if (failure.get() != null || System.nanoTime() > deadline) {
                fail("the edit [" + value + "] was not published while the first fan-out was held"
                        + (failure.get() == null ? "" : ", a thread failed with: " + failure.get()));
            }
            Thread.sleep(10);
        }
    }

    /**
     * Returns once the thread has ended or waits. The state is read only to give a fan-out that
     * takes no turn the time to run before the release, so that it shows in what the listener was
     * handed. Code that takes turns passes whatever the state answers, because its fan-out samples
     * when its turn comes.
     */
    private void awaitEndedOrWaiting(Thread thread) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (thread.getState() != Thread.State.TERMINATED && thread.getState() != Thread.State.WAITING) {
            if (System.nanoTime() > deadline) {
                fail("the thread [" + thread.getName() + "] neither ended nor waited");
            }
            Thread.sleep(10);
        }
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
     * Holds one nominated thread inside the property update fan-out, counts every fan-out it sees,
     * and records what each one handed it when its work ends, as a listener that configures a
     * shared object does. The fan-out is the last step of a rebuild, so a thread parked there has
     * committed its edit and published its snapshot: that is the window a refresh tick or a later
     * edit has to survive.
     */
    static class RefreshParkingListener implements PropertyUpdateListener {

        private volatile Thread threadToPark;
        private volatile CountDownLatch parked = new CountDownLatch(1);
        private volatile CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger fanOutsSeen = new AtomicInteger();
        private final AtomicInteger fanOutsInside = new AtomicInteger();
        private volatile boolean sawTwoFanOutsAtOnce;
        private final List<Object> handed = new CopyOnWriteArrayList<>();

        void parkNextFanOutOf(Thread editor) {
            parked = new CountDownLatch(1);
            released = new CountDownLatch(1);
            sawTwoFanOutsAtOnce = false;
            handed.clear();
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

        /** What each fan-out handed over, in the order their work ended, since the last arming. */
        List<Object> handed() {
            return handed;
        }

        /** Whether a fan-out entered while another was inside, since the last arming. */
        boolean sawTwoFanOutsAtOnce() {
            return sawTwoFanOutsAtOnce;
        }

        @Override
        public void updateProperties(Map<SMPPropertyEnum, Object> properties) {
            fanOutsSeen.incrementAndGet();
            if (fanOutsInside.incrementAndGet() > 1) {
                sawTwoFanOutsAtOnce = true;
            }
            try {
                parkWhenNominated();
                // recorded when the work ends, as a listener that configures a shared object does
                handed.add(properties.get(SMPPropertyEnum.SMP_INSTANCE_NAME));
            } finally {
                fanOutsInside.decrementAndGet();
            }
        }

        private void parkWhenNominated() {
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
