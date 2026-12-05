package eu.europa.ec.edelivery.smp.config;

/**
 * A value-parse failure that must not fall through the resolution ladder. It marks a non-recoverable
 * error (a decryption or encryption-key failure) where substituting a lower source would silently
 * replace a secret with a default and disable the feature that depends on it (keystore, truststore,
 * mail or proxy credentials). {@link HarmonyConfigurationResolver} rethrows it to abort the rebuild,
 * in contrast to a recoverable validation error (a malformed tuning value) which logs an ERROR and
 * falls through to the next source.
 */
public final class HarmonyFatalValueException extends RuntimeException {

    public HarmonyFatalValueException(String message, Throwable cause) {
        super(message, cause);
    }
}
