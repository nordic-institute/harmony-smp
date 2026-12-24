package eu.europa.ec.edelivery.smp.exceptions;

import java.nio.file.Path;

/**
 * Refuses a write the delivery medium cannot take. The operator chooses how a file arrives, and
 * that choice decides what the platform may do with it: a single file mounted onto its destination
 * cannot be replaced by a rename, because the mount point is what the rename would have to unlink,
 * and a read-only delivery cannot be written at all.
 *
 * <p>Unchecked like the lock refusal beside it, so it crosses the services' declared signatures
 * and reaches the controllers, which answer it inside their own error-body convention.
 *
 * <p>The message states the fact and names the path.
 */
public final class HarmonyImmutableDeliveryException extends RuntimeException {

    /** How the destination is delivered, which is what decides the refusal and its wording. */
    public enum DeliveryShape {

        /** A single file mounted onto the destination, which a rename cannot replace. */
        SINGLE_FILE_MOUNT,

        /**
         * A delivery the filesystem refuses to write, the file itself or the directory holding it.
         */
        READ_ONLY_DELIVERY
    }

    public HarmonyImmutableDeliveryException(Path destination, DeliveryShape deliveryShape, Throwable cause) {
        super(refusalMessage(destination, deliveryShape), cause);
    }

    private static String refusalMessage(Path destination, DeliveryShape deliveryShape) {
        return switch (deliveryShape) {
            case SINGLE_FILE_MOUNT -> "Could not replace [" + destination
                    + "]: the destination is a single-file mount, which a rename cannot replace.";
            case READ_ONLY_DELIVERY -> "Could not write [" + destination
                    + "]: the destination is a read-only delivery.";
        };
    }
}
