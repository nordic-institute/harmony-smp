package eu.europa.ec.edelivery.smp.exceptions;

/**
 * Refuses a change to a property whose value is provided by the deployment environment. The
 * environment outranks the administration console, so applying the change would leave the console
 * showing a value the next read overrides, and silently ignoring it would report a success that never
 * happened.
 *
 * <p>The message states the fact and nothing else: which property, through which channel, and which
 * variable carries it. It serves the logs and any client that renders no message of its own. What an
 * operator should do about it depends on what the property governs, so the remediation is composed by
 * the client from the fields below, in one place per frontend.
 */
public final class HarmonyPropertyLockedException extends RuntimeException {

    private final String property;
    private final String lockedByChannel;
    private final String lockedByVariable;

    public HarmonyPropertyLockedException(String property, String lockedByChannel, String lockedByVariable) {
        super("Property [" + property + "] is provided by the deployment environment through the ["
                + lockedByChannel + "] variable [" + lockedByVariable + "]");
        this.property = property;
        this.lockedByChannel = lockedByChannel;
        this.lockedByVariable = lockedByVariable;
    }

    public String getProperty() {
        return property;
    }

    /**
     * The channel the value arrives through: an operator variable, a deprecated alias, a raw variable
     * or a platform-computed one.
     */
    public String getLockedByChannel() {
        return lockedByChannel;
    }

    /** The variable an operator would act on: the current name, the deprecated alias, or the raw name. */
    public String getLockedByVariable() {
        return lockedByVariable;
    }
}
