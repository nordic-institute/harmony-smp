package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyGenerationLockTest {

    /** Long enough that no claim goes stale while a case runs. */
    private static final Duration NEVER_STALE = Duration.ofSeconds(30);
    /** Short enough that a claim left behind is taken over within a case. */
    private static final Duration QUICKLY_STALE = Duration.ofMillis(300);
    private static final Duration PATIENT = Duration.ofSeconds(30);
    /**
     * Short enough to give up well before a refreshed claim could go stale under {@link
     * #QUICKLY_STALE}.
     */
    private static final Duration IMPATIENT = Duration.ofMillis(100);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(20);

    @TempDir
    Path securityFolder;

    @Test
    @Timeout(60)
    void aFreeLockIsClaimedAndNamesItsHolder() throws IOException {
        HarmonyGenerationLock lock = acquire(NEVER_STALE, PATIENT);

        assertTrue(Files.isDirectory(lockDirectory()));
        assertFalse(Files.readString(lockDirectory().resolve("owner")).isBlank(),
                "an operator finding a lock must be able to see which node holds it");

        lock.release();
        assertFalse(Files.exists(lockDirectory()));
        assertTrue(Files.isRegularFile(leaseFile()), "the lease outlives the release, so every node locks one inode");
        assertEquals(0L, Files.size(leaseFile()), "the lease carries nothing: it is ownership, never a claim");
    }

    @Test
    @Timeout(60)
    void aWaitingNodeProceedsWhenTheHolderReleases() throws Exception {
        HarmonyGenerationLock held = acquire(NEVER_STALE, PATIENT);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch waiterStarted = new CountDownLatch(1);
        AtomicInteger acquisitions = new AtomicInteger();

        Thread waiter = new Thread(() -> {
            waiterStarted.countDown();
            try {
                acquire(NEVER_STALE, PATIENT).release();
                acquisitions.incrementAndGet();
            } catch (RuntimeException thrown) {
                failure.set(thrown);
            }
        });
        waiter.start();
        waiterStarted.await();
        waiter.join(100);
        assertTrue(waiter.isAlive(), "the second node must wait rather than provision in parallel");

        held.release();
        waiter.join();

        assertNull(failure.get());
        assertEquals(1, acquisitions.get());
    }

    @Test
    @Timeout(60)
    void aLockLeftBehindByADeadHolderIsTakenOverAndItsDisplacedClaimIsSweptAtRelease() throws IOException {
        givenAClaimNobodyRefreshes();

        HarmonyGenerationLock taken = acquire(QUICKLY_STALE, PATIENT);

        assertTrue(Files.isDirectory(lockDirectory()), "the dead holder's claim was displaced and taken over");
        taken.release();
        assertNoStaleClaimRemains();
    }

    @Test
    @Timeout(60)
    void aLiveHolderIsNeverDisplacedEvenWhenItsClaimLooksAbandoned() throws IOException {
        // two nodes that judge one claim abandoned at the same moment must not both take it over:
        // whether a holder is alive is said by its lease, never by the age of its claim, so a
        // contender that finds the lease taken waits, and gives up, while the holder works on
        HarmonyGenerationLock held = acquire(QUICKLY_STALE, PATIENT);
        Files.setLastModifiedTime(lockDirectory(), staleMoment());

        assertThrows(SMPRuntimeException.class, () -> acquire(QUICKLY_STALE, IMPATIENT),
                "a claim that looks abandoned is not taken over while its holder lives");

        assertTrue(Files.isDirectory(lockDirectory()), "the live holder keeps its claim");
        assertNoStaleClaimRemains();
        held.release();
        assertFalse(Files.exists(lockDirectory()));
        assertNoStaleClaimRemains();
    }

    @Test
    @Timeout(60)
    void aLeaseThatCannotBeOpenedRefusesNamingItAndClaimsNothing() throws IOException {
        // a security directory whose lease cannot be opened is a configuration this node refuses,
        // never a reason to fall back to the claim's age: without the lease the takeover would be
        // the check-then-move the lease exists to replace
        Files.createDirectory(leaseFile());

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> acquire(NEVER_STALE, PATIENT));

        assertTrue(refusal.getMessage().contains(leaseFile().toString()));
        assertTrue(refusal.getMessage().contains("advisory file locks visible to every node"));
        assertFalse(Files.exists(lockDirectory()), "nothing is claimed under a lease this node could not take");
    }

    @Test
    @Timeout(60)
    void aNodeWaitingBeyondItsBudgetRefusesAndInstructsDisplacement() {
        // a holder that keeps its claim fresh is never displaced, so the waiting node eventually
        // gives up. Its instruction must not destroy evidence: it stays conditional on no node
        // provisioning, and it displaces the claim to a name the next winner's stale-claim glob
        // recognizes, never removes it.
        HarmonyGenerationLock held = acquire(NEVER_STALE, PATIENT);

        SMPRuntimeException refusal = assertThrows(SMPRuntimeException.class,
                () -> acquire(NEVER_STALE, IMPATIENT));

        assertTrue(refusal.getMessage().contains(lockDirectory().toString()));
        assertTrue(refusal.getMessage().contains("if no node is provisioning"));
        assertTrue(refusal.getMessage().contains("leave the lease file [" + leaseFile() + "] where it is"));
        Matcher instructedMove = Pattern.compile("mv '[^']+' '([^']+)'").matcher(refusal.getMessage());
        assertTrue(instructedMove.find(), "the remediation instructs a displacement");
        assertTrue(instructedMove.group(1).startsWith(securityFolder.resolve(
                        HarmonyGenerationLock.STALE_LOCK_PREFIX).toString()),
                "the instructed target is one the stale-claim glob recognizes");
        held.release();
    }

    @Test
    @Timeout(60)
    void aHolderThatReportsProgressIsNeverDisplaced() throws IOException {
        // a slow but living generation must keep its lock: the heartbeat is what says it is alive
        HarmonyGenerationLock held = acquire(NEVER_STALE, PATIENT);
        Files.setLastModifiedTime(lockDirectory(), staleMoment());

        held.recordProgress();

        assertThrows(SMPRuntimeException.class, () -> acquire(QUICKLY_STALE, IMPATIENT));
        held.release();
    }

    @Test
    void theProvisioningDeclaresATimingThatCuresADeadHolderBeforeAnyNodeGivesUp() {
        // a node whose peer died is cured by the takeover, never by the refusal, which exists for a
        // peer that is still alive and still working
        assertTrue(HarmonySecurityMaterialProvisioner.LOCK_STALE_AFTER
                .compareTo(HarmonySecurityMaterialProvisioner.LOCK_DEADLINE) < 0);
        assertTrue(HarmonySecurityMaterialProvisioner.LOCK_POLL_INTERVAL
                .compareTo(HarmonySecurityMaterialProvisioner.LOCK_STALE_AFTER) < 0);
    }

    private HarmonyGenerationLock acquire(Duration staleAfter, Duration deadline) {
        return HarmonyGenerationLock.acquire(securityFolder, staleAfter, POLL_INTERVAL, deadline);
    }

    private void givenAClaimNobodyRefreshes() throws IOException {
        Files.createDirectory(lockDirectory());
        Files.setLastModifiedTime(lockDirectory(), staleMoment());
    }

    private Path lockDirectory() {
        return securityFolder.resolve(HarmonyGenerationLock.LOCK_DIRECTORY_NAME);
    }

    private Path leaseFile() {
        return securityFolder.resolve(HarmonyGenerationLock.LEASE_FILE_NAME);
    }

    private static FileTime staleMoment() {
        return FileTime.from(Instant.now().minus(QUICKLY_STALE).minusSeconds(1));
    }

    private void assertNoStaleClaimRemains() throws IOException {
        try (var entries = Files.newDirectoryStream(securityFolder, HarmonyGenerationLock.STALE_LOCK_PREFIX + "*")) {
            assertFalse(entries.iterator().hasNext(), "the release sweeps the claim it took over");
        }
    }
}
