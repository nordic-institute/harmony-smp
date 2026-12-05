package eu.europa.ec.edelivery.smp.testutil;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;

public final class HarmonyBootProvenanceFixture {

    private HarmonyBootProvenanceFixture() {
    }

    public static HarmonyProvenance captureBootProvenance() {
        try {
            return HarmonyProvenance.requirePublishedBootProvenance();
        } catch (IllegalStateException absentPublication) {
            if (!absentPublication.getMessage().startsWith("No boot provenance was published:")) {
                throw absentPublication;
            }
            return null;
        }
    }
}
