package eu.europa.ec.edelivery.smp.data.ui;

/**
 * The body of a refused change to an environment-provided property: the facts a client needs to
 * explain the refusal, and no rendered sentence. The same lock is remedied differently depending on
 * what the property governs, so the wording belongs to the client that knows its reader, in one place
 * per frontend.
 */
public record HarmonyPropertyLockedRO(String property, String lockedByChannel, String lockedByVariable) {
}
