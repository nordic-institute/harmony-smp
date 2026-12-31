package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException.DeliveryShape;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;

public final class HarmonyFileWriter {

    /** The mode a store the service reads settles under, whichever front publishes it. */
    public static final String SERVICE_GROUP_READABLE = "rw-r-----";

    /** The mode used by callers publishing files that hold a secret. */
    public static final String OWNER_ONLY = "rw-------";

    /** Fills the temporary file, for content a tool writes itself rather than handing over. */
    public interface IoConsumer {
        void accept(Path target) throws IOException;
    }

    private HarmonyFileWriter() {
    }

    /** Creation under the caller's exclusion, refusing an occupied name before publication. */
    static void writeNew(Path destination, byte[] content, String mode) throws IOException {
        stageThenPublish(destination, temp -> Files.write(temp, content), mode, HarmonyFileWriter::createWithStaged);
    }

    public static void writeAtomically(Path destination, byte[] content, String mode) {
        writeAtomically(destination, temp -> Files.write(temp, content), mode);
    }

    /**
     * The same guarantee for content a tool writes itself, which fills the temporary file instead
     * of handing over bytes. The mode is still set before the producer runs, so the content is
     * never readable under a wider mode than the one it settles under.
     */
    public static void writeAtomically(Path destination, IoConsumer producer, String mode) {
        try {
            stageThenPublish(destination, producer, mode, HarmonyFileWriter::replaceWithStaged);
        } catch (IOException writeFailure) {
            throw new IllegalStateException("Could not write [" + destination + "]", writeFailure);
        }
    }

    /** How a staged file reaches its name, which is all the fronts differ in. */
    @FunctionalInterface
    private interface Publication {

        void publish(Path staged, Path destination) throws IOException;
    }

    /**
     * The staging every front shares: the content lands complete in a temporary file beside the
     * destination, under its final mode before a byte exists in it, and only then does the given
     * publication carry it to its name. The temporary file is removed on every failing path,
     * including the one that ends in a refusal, so nothing is left beside the destination for a
     * later run to find.
     */
    private static void stageThenPublish(Path destination, IoConsumer producer, String mode, Publication publication)
            throws IOException {
        Path directory = destination.toAbsolutePath().getParent();
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, destination.getFileName().toString(), ".tmp");
            try {
                Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString(mode));
                producer.accept(temp);
                publication.publish(temp, destination);
            } catch (IOException | RuntimeException writeFailure) {
                deleteSuppressingCleanupFailure(temp, writeFailure);
                throw writeFailure;
            }
        } catch (FileSystemException fileSystemFailure) {
            // A read-only delivery fails at whichever step reaches the medium first: a read-only
            // directory stops the temporary file from being created, long before any rename.
            if (HarmonyDeliveryDiagnosis.readOnlyDelivery(fileSystemFailure)) {
                throw new HarmonyImmutableDeliveryException(
                        destination, DeliveryShape.READ_ONLY_DELIVERY, fileSystemFailure);
            }
            throw fileSystemFailure;
        }
    }

    /**
     * The only rename in this class. Whatever the destination holds gives way to the staged file,
     * which is what makes this a replacement.
     */
    private static void replaceWithStaged(Path staged, Path destination) throws IOException {
        try {
            Files.move(staged, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (FileSystemException renameFailure) {
            if (Files.exists(destination) && HarmonyDeliveryDiagnosis.diagnoseMountPoint(destination)) {
                throw new HarmonyImmutableDeliveryException(
                        destination, DeliveryShape.SINGLE_FILE_MOUNT, renameFailure);
            }
            throw renameFailure;
        }
    }

    /**
     * The same rename behind a refusal, so an occupied name stops the publication before it reaches
     * the medium. The refusal is what the caller's exclusion is worth: the rename itself replaces
     * on this platform whether or not it is asked to.
     */
    private static void createWithStaged(Path staged, Path destination) throws IOException {
        if (destinationTaken(destination)) {
            throw new FileAlreadyExistsException(destination.toString());
        }
        replaceWithStaged(staged, destination);
    }

    /**
     * Whether the name is taken, answered without following a final symbolic link, so a link whose
     * referent is gone still counts as taken: the name is occupied and a creation has no right to
     * it. A name that cannot be inspected stops the publication instead of reading as free.
     */
    static boolean destinationTaken(Path destination) throws IOException {
        try {
            Files.readAttributes(destination, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return true;
        } catch (NoSuchFileException free) {
            return false;
        }
    }

    /** A failure to remove the temp file never replaces the write failure that caused it. */
    private static void deleteSuppressingCleanupFailure(Path temp, Exception writeFailure) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException cleanupFailure) {
            writeFailure.addSuppressed(cleanupFailure);
        }
    }

}
