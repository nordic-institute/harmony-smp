package eu.europa.ec.edelivery.smp.data.ui;

/**
 * The body of a change refused because the property belongs to the security material the application
 * holds custody of. It carries the property and nothing else: the refusal has no variable to name and
 * no channel to explain, so the only sentence there is belongs to the client that knows its reader.
 *
 * <p>The field name is what tells this refusal apart from an environment lock, which answers with the
 * same status and a body of its own.
 */
public record HarmonyPropertyCustodyRO(String propertyUnderCustody) {
}
