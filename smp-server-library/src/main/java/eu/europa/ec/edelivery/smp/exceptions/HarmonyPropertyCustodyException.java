package eu.europa.ec.edelivery.smp.exceptions;

/**
 * Refuses a change to a property that is part of the security material the application provisioned
 * and keeps custody of. The store passwords and the encryption key file name are the custody itself:
 * the value in the configuration is what opens the artifact on disk, so rewriting the value alone
 * leaves the application unable to open its own stores at the next start, far from this request.
 *
 * <p>This is not an environment lock. Nothing outranks the console here: the material simply has
 * another owner, and the way to change it is to change the artifact, not the value beside it.
 */
public final class HarmonyPropertyCustodyException extends RuntimeException {

    private final String property;

    public HarmonyPropertyCustodyException(String property) {
        super("Property [" + property + "] belongs to the security material the application provisioned and holds"
                + " custody of, so it cannot be changed through the administration console");
        this.property = property;
    }

    public String getProperty() {
        return property;
    }
}
