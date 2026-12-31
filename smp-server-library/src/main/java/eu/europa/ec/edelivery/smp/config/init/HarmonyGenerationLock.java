package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import org.apache.commons.lang3.StringUtils;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.ERROR;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.CONFIGURATION;

/**
 * Mutual exclusion for the generation, over the security directory the cluster shares, carried
 * by two files. A directory is the claim: its creation is atomic on every filesystem the
 * deployment supports, its modification time is the holder's heartbeat, and it outlives the
 * holder's death as the evidence that a generation crashed. An empty lease file beside it,
 * created once and never removed, is the ownership: a node inspects, displaces, refreshes or
 * releases the claim only while it holds the exclusive native lock on that lease. The lease
 * dies with the process and its file is never replaced, so a verdict formed on one claim can
 * never be applied to a successor another node installed at the same path, and the release of
 * one node can never remove the claim of another.
 *
 * <p>A holder that dies leaves its claim behind and its lease free. Once the claim stops being
 * refreshed for longer than the staleness the caller declares, the node holding the lease moves
 * it aside under a name of its own and takes the lock, and sweeps the displaced claim when it
 * releases. The claim says who held the directory and for how long, never what the files beside
 * it are: a store file without its row is the operator's to judge whatever claim sits beside it.
 *
 * <p>The timing belongs to the caller, which owns the provisioning policy: this class is the
 * mechanism over the shared volume and holds no schedule of its own.
 */
final class HarmonyGenerationLock {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyGenerationLock.class);

    static final String LOCK_DIRECTORY_NAME = ".harmony-smp-provision.lock";
    static final String STALE_LOCK_PREFIX = ".harmony-smp-provision.stale.";
    static final String LEASE_FILE_NAME = ".harmony-smp-provision.lease";

    private final Path lockDirectory;
    private final Lease lease;

    private HarmonyGenerationLock(Path lockDirectory, Lease lease) {
        this.lockDirectory = lockDirectory;
        this.lease = lease;
    }

    /**
     * @param staleAfter   a claim not refreshed for this long belongs to a holder that is gone
     * @param pollInterval how long this node sleeps between attempts while another holds the lock
     * @param deadline     how long this node waits in total before refusing and naming the directory
     */
    static HarmonyGenerationLock acquire(Path securityFolder, Duration staleAfter, Duration pollInterval,
                                  Duration deadline) {
        Path lockDirectory = securityFolder.resolve(LOCK_DIRECTORY_NAME);
        Path leaseFile = securityFolder.resolve(LEASE_FILE_NAME);
        long expiry = System.nanoTime() + deadline.toNanos();
        while (true) {
            Lease lease = Lease.tryTake(leaseFile);
            if (lease != null) {
                boolean claimed = false;
                try {
                    claimed = claimUnderLease(lockDirectory, securityFolder, staleAfter);
                } finally {
                    if (!claimed) {
                        // a claim younger than the staleness with nobody on its lease: its holder
                        // died moments ago, or holds it from a node this filesystem does not show.
                        // The age of the claim decides
                        lease.close();
                    }
                }
                if (claimed) {
                    return new HarmonyGenerationLock(lockDirectory, lease);
                }
            }
            if (System.nanoTime() > expiry) {
                // Move the claim aside rather than delete it: it still names the holder an operator
                // may have to look at, and the name is the one the takeover uses, so the next
                // winner sweeps it at its release. The lease stays where it is: a waiter may hold
                // its inode open, and a replacement would split the ownership
                throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                        "Another node has been provisioning the security material in [" + securityFolder
                                + "] for longer than " + deadline.toSeconds() + " seconds. Check the other nodes of"
                                + " this installation, and if no node is provisioning, leave the lease file ["
                                + leaseFile + "] where it is and move the claim aside with:"
                                + " mv '" + lockDirectory + "' '" + securityFolder.resolve(STALE_LOCK_PREFIX
                                + "manual") + "'");
            }
            sleep(pollInterval);
        }
    }

    /**
     * Removes the claim a generation that had already committed its rows left behind: a process
     * that died between its commit and its release leaves a fresh claim, and every later healthy
     * boot validates its rows and files without contending and would keep that claim for ever as
     * false evidence of a provisioning in flight. Runs on that lock-free path only when a claim or
     * the wreckage of one is present, takes the lease without waiting, and leaves everything to a
     * node that holds it.
     */
    static void clearCompletedGenerationClaim(Path securityFolder) {
        Path lockDirectory = securityFolder.resolve(LOCK_DIRECTORY_NAME);
        if (!Files.exists(lockDirectory) && !hasStaleClaim(securityFolder)) {
            return;
        }
        Lease lease = Lease.tryTake(securityFolder.resolve(LEASE_FILE_NAME));
        if (lease == null) {
            LOG.info("A generation lock is present in [{}] and another node holds its lease, leaving it to"
                    + " that node", securityFolder);
            return;
        }
        try {
            LOG.warn("The security material is settled and [{}] still holds a generation claim or the"
                    + " wreckage of one, left by a generation that had already completed, removing it",
                    securityFolder);
            removeClaim(lockDirectory);
            clearStaleClaims(securityFolder);
        } finally {
            lease.close();
        }
    }

    /** Refreshes the heartbeat, so a slow but living generation is never displaced. */
    void recordProgress() {
        try {
            Files.setLastModifiedTime(lockDirectory, FileTime.from(Instant.now()));
        } catch (IOException touchFailure) {
            LOG.warn("Could not refresh the generation lock [{}]: [{}]", lockDirectory, touchFailure.getMessage());
        }
    }

    /**
     * Releases the claim and clears the wreckage of any generation this node took over, all of it
     * while the lease is still held so no other node can publish under this cleanup, and gives the
     * lease back last.
     */
    void release() {
        try {
            removeClaim(lockDirectory);
            clearStaleClaims(lockDirectory.getParent());
        } finally {
            lease.close();
        }
    }

    /** Claims the directory, displacing an abandoned claim first. Runs only under the lease. */
    private static boolean claimUnderLease(Path lockDirectory, Path securityFolder, Duration staleAfter) {
        if (claim(lockDirectory)) {
            return true;
        }
        if (!isAbandoned(lockDirectory, staleAfter)) {
            return false;
        }
        displaceAbandonedClaim(lockDirectory, securityFolder, staleAfter);
        return claim(lockDirectory);
    }

    private static boolean claim(Path lockDirectory) {
        try {
            Files.createDirectory(lockDirectory);
        } catch (FileAlreadyExistsException heldByAnotherNode) {
            return false;
        } catch (IOException unwritable) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not create the generation lock [" + lockDirectory + "]: " + unwritable.getMessage()
                            + ". The security directory must be writable by the service.");
        }
        OwnerFile.write(lockDirectory);
        return true;
    }

    private static boolean isAbandoned(Path lockDirectory, Duration staleAfter) {
        try {
            return Files.getLastModifiedTime(lockDirectory).toInstant()
                    .isBefore(Instant.now().minus(staleAfter));
        } catch (IOException released) {
            // the holder released it between our attempt and this check: try to claim it again
            return false;
        }
    }

    private static void displaceAbandonedClaim(Path lockDirectory, Path securityFolder, Duration staleAfter) {
        Path displaced = securityFolder.resolve(STALE_LOCK_PREFIX + OwnerFile.nodeAndProcess());
        try {
            Files.move(lockDirectory, displaced, StandardCopyOption.ATOMIC_MOVE);
            LOG.warn("The generation lock [{}] was abandoned for longer than {} seconds, taking it over",
                    lockDirectory, staleAfter.toSeconds());
        } catch (NoSuchFileException movedByHand) {
            // an operator's remediation moved it aside between the check and the move, nothing is
            // left to displace
            LOG.debug("The abandoned generation lock [{}] was already moved aside", lockDirectory);
        } catch (IOException displaceFailure) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not take over the abandoned generation lock [" + lockDirectory + "]: "
                            + displaceFailure.getMessage());
        }
    }

    private static void removeClaim(Path lockDirectory) {
        try {
            Files.deleteIfExists(lockDirectory.resolve(OwnerFile.NAME));
            Files.deleteIfExists(lockDirectory);
        } catch (IOException releaseFailure) {
            LOG.warn("Could not release the generation lock [{}]: [{}]", lockDirectory, releaseFailure.getMessage());
        }
    }

    private static boolean hasStaleClaim(Path securityFolder) {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(securityFolder, STALE_LOCK_PREFIX + "*")) {
            return entries.iterator().hasNext();
        } catch (IOException unreadable) {
            LOG.warn("Could not inspect [{}] for an abandoned generation lock: [{}]", securityFolder,
                    unreadable.getMessage());
            return false;
        }
    }

    private static void clearStaleClaims(Path securityFolder) {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(securityFolder, STALE_LOCK_PREFIX + "*")) {
            for (Path stale : entries) {
                Files.deleteIfExists(stale.resolve(OwnerFile.NAME));
                Files.deleteIfExists(stale);
            }
        } catch (IOException unreadable) {
            LOG.warn("Could not clear the abandoned generation locks in [{}]: [{}]", securityFolder,
                    unreadable.getMessage());
        }
    }

    private static void sleep(Duration pollInterval) {
        try {
            Thread.sleep(pollInterval.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Interrupted while waiting for another node to finish provisioning the security material");
        }
    }

    /**
     * The ownership of the claim: the exclusive native lock on a file created once and never
     * removed, so every node locks one inode and no waiter can hold an identity a successor
     * replaced. The lock ends with the channel or the process, never with the claim. The boot pass
     * opens one channel on the lease at a time, and a second one in the same process is reported
     * by the JVM as overlapping, which reads here as taken, the way a peer's lock does.
     */
    private static final class Lease {

        private final Path path;
        private final FileChannel channel;

        private Lease(Path path, FileChannel channel) {
            this.path = path;
            this.channel = channel;
        }

        /** The lease, or null when another node, or another thread of this process, holds it. */
        static Lease tryTake(Path path) {
            FileChannel channel;
            try {
                channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ,
                        StandardOpenOption.WRITE);
            } catch (IOException unwritable) {
                throw refusal(path, unwritable);
            }
            try {
                if (channel.tryLock() != null) {
                    return new Lease(path, channel);
                }
            } catch (OverlappingFileLockException heldInThisProcess) {
                // taken, like a lock another process holds
            } catch (IOException unsupported) {
                closeQuietly(channel, path);
                throw refusal(path, unsupported);
            }
            closeQuietly(channel, path);
            return null;
        }

        /** Gives the lease back: closing the channel releases the native lock. */
        void close() {
            closeQuietly(channel, path);
        }

        private static void closeQuietly(FileChannel channel, Path path) {
            try {
                channel.close();
            } catch (IOException closeFailure) {
                LOG.warn("Could not close the generation lease [{}]: [{}]", path, closeFailure.getMessage());
            }
        }

        private static SMPRuntimeException refusal(Path path, IOException failure) {
            return new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not take the generation lease [" + path + "]: " + failure.getMessage()
                            + ". The security directory must be writable by the service, and when nodes share it"
                            + " its filesystem must make advisory file locks visible to every node.");
        }
    }

    /** Names the holder, so an operator finding a lock knows which node to look at. */
    private static final class OwnerFile {

        static final String NAME = "owner";

        private OwnerFile() {
        }

        static void write(Path lockDirectory) {
            String owner = nodeAndProcess() + " at " + Instant.now();
            try {
                Files.writeString(lockDirectory.resolve(NAME), owner + System.lineSeparator(),
                        StandardCharsets.UTF_8);
            } catch (IOException writeFailure) {
                LOG.warn("Could not name the holder of the generation lock [{}]: [{}]", lockDirectory,
                        writeFailure.getMessage());
            }
        }

        static String nodeAndProcess() {
            String node = System.getenv("HARMONY_NODE_ID");
            if (StringUtils.isBlank(node)) {
                node = "node";
            }
            return node + "." + ProcessHandle.current().pid();
        }
    }
}
