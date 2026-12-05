package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException.DeliveryShape;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Optional;

public final class HarmonyDeliveryDiagnosis {

    private static final String MOUNTINFO = "/proc/self/mountinfo";

    /** The mount point is the fifth field of a mountinfo line, counting from one. */
    private static final int MOUNT_POINT_FIELD = 5;

    private static final String READ_ONLY_FILESYSTEM = "Read-only file system";

    private HarmonyDeliveryDiagnosis() {
    }

    /**
     * What a console change to the store at this path will meet, asked without writing: the
     * destination is a single file the operator mounted, which a rename cannot replace, or a
     * read-only delivery, or neither. The answer is empty, never a refusal, when the medium cannot
     * be inspected: a store that is served answers for itself at the write.
     */
    public static Optional<DeliveryShape> deliveryShape(Path path) {
        Path mountinfo = Paths.get(MOUNTINFO);
        List<String> mountinfoLines = List.of();
        boolean readOnly = false;
        try {
            if (Files.isReadable(mountinfo)) {
                mountinfoLines = Files.readAllLines(mountinfo, StandardCharsets.UTF_8);
            }
            readOnly = Files.getFileStore(path).isReadOnly();
        } catch (IOException | RuntimeException uninspectable) {
            return Optional.empty();
        }
        return deliveryShape(path, mountinfoLines, readOnly);
    }

    /** Classifies the destination from mount-table content and the filesystem's read-only state. */
    static Optional<DeliveryShape> deliveryShape(Path path, List<String> mountinfoLines, boolean readOnlyStore) {
        if (diagnoseMountPoint(path, mountinfoLines)) {
            return Optional.of(DeliveryShape.SINGLE_FILE_MOUNT);
        }
        if (readOnlyStore) {
            return Optional.of(DeliveryShape.READ_ONLY_DELIVERY);
        }
        return Optional.empty();
    }

    /**
     * The platform pins a UTF-8 C locale on both substrates, so the reason the filesystem reports
     * is this text and not a translation of it. The message is consulted too, because the reason
     * is only populated when the failure carries one.
     */
    static boolean readOnlyDelivery(FileSystemException fileSystemFailure) {
        return reports(fileSystemFailure.getReason()) || reports(fileSystemFailure.getMessage());
    }

    private static boolean reports(String reported) {
        return reported != null && reported.contains(READ_ONLY_FILESYSTEM);
    }

    /**
     * Whether the destination is itself a mount point, which is what makes a rename onto it
     * impossible. The kernel answers this in a file that costs nothing to read, and the question
     * is only ever asked once a rename has already failed. A host that does not publish it leaves
     * the failure shape as the sole witness, and that shape has no other producer in practice, so
     * the answer is yes rather than an errno travelling on to the operator.
     */
    static boolean diagnoseMountPoint(Path destination) {
        Path mountinfo = Paths.get(MOUNTINFO);
        if (!Files.isReadable(mountinfo)) {
            return true;
        }
        try {
            return diagnoseMountPoint(destination, Files.readAllLines(mountinfo, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException diagnosisFailure) {
            return true;
        }
    }

    /** Compares the destination with the mount points declared in the supplied table. */
    static boolean diagnoseMountPoint(Path destination, List<String> mountinfoLines) {
        String absoluteDestination = destination.toAbsolutePath().normalize().toString();
        return mountinfoLines.stream()
                .map(HarmonyDeliveryDiagnosis::mountPointOf)
                .anyMatch(absoluteDestination::equals);
    }

    private static String mountPointOf(String mountinfoLine) {
        String[] fields = mountinfoLine.split(" ");
        return fields.length < MOUNT_POINT_FIELD ? "" : unescape(fields[MOUNT_POINT_FIELD - 1]);
    }

    /**
     * Undoes the octal escapes the kernel writes for the characters that would otherwise split a
     * field: space, tab, newline and the backslash itself. Decoding runs left to right in one
     * pass, so an escaped backslash never re-enters the decoder as the start of another escape.
     */
    private static String unescape(String field) {
        StringBuilder unescaped = new StringBuilder(field.length());
        for (int index = 0; index < field.length(); index++) {
            if (field.charAt(index) == '\\' && octalTripleAt(field, index + 1)) {
                unescaped.append((char) Integer.parseInt(field.substring(index + 1, index + 4), 8));
                index += 3;
            } else {
                unescaped.append(field.charAt(index));
            }
        }
        return unescaped.toString();
    }

    private static boolean octalTripleAt(String field, int start) {
        if (start + 3 > field.length()) {
            return false;
        }
        for (int index = start; index < start + 3; index++) {
            if (field.charAt(index) < '0' || field.charAt(index) > '7') {
                return false;
            }
        }
        return true;
    }

}
