package eu.europa.ec.edelivery.smp.security.material;

/**
 * A refusal of the TLS material provisioning run. The service does not start: the remediation is an
 * operator decision and guessing one would either destroy material or serve an endpoint the
 * operator never chose.
 *
 * <p>Every refusal is raised in the assessment pass, before anything on the volume is touched, so a
 * refused start leaves the material exactly as it was found and the operator can act on it.
 */
final class HarmonyProvisionRefusal extends RuntimeException {

    /** The material or input that caused the provisioning refusal. */
    enum Reason {
        /**
         * The selected password does not open a store that exists, or is empty for one about to be
         * created.
         */
        STORE_PASSWORD_REJECTED,
        /**
         * A PKCS12 store password carries characters outside printable ASCII, which the Java
         * platform rejects.
         */
        STORE_PASSWORD_NOT_ASCII,
        /**
         * A store file, its location or the password file beside it exists but cannot be read,
         * parsed or used as a store: a file fault, not a password fault.
         */
        STORE_UNREADABLE,
        /** A keystore is about to be generated and no certificate subject was passed for it. */
        CERTIFICATE_SUBJECT_MISSING
    }

    private final Reason reason;

    HarmonyProvisionRefusal(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    Reason getReason() {
        return reason;
    }
}
