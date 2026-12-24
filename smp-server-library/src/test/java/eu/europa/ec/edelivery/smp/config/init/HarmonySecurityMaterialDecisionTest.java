package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreState;
import org.junit.jupiter.api.Test;

import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.FAIL_HALF_RESET;
import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.FAIL_MISSING_STORES;
import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.FAIL_STORE_LOST;
import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.GENERATE;
import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.VALIDATE_ADOPT;
import static eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialDecision.StoreAction.VALIDATE_KEEP;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HarmonySecurityMaterialDecisionTest {

    @Test
    void aRecordedStoreWithItsFileIsKept() {
        // the feed is indifferent here: a recorded store is this installation's own either way, and
        // an operator password over it is a re-key, never a different custody
        assertEquals(VALIDATE_KEEP, decide(rowAndFile(), false));
        assertEquals(VALIDATE_KEEP, decide(rowFeedAndFile(), true));
    }

    @Test
    void aRecordedStoreWithoutItsFileRefuses() {
        // the file is written before the row commits, so a committed row with no file can only mean
        // lost disk state, never a generation still in flight
        assertEquals(FAIL_MISSING_STORES, decide(rowOnly(), true));
        assertEquals(FAIL_MISSING_STORES, decide(rowAndFeed(), true));
    }

    @Test
    void aStoreFileTheOperatorClaimsWithItsPasswordIsAdopted() {
        assertEquals(VALIDATE_ADOPT, decide(feedAndFile(), false));
        assertEquals(VALIDATE_ADOPT, decide(feedAndFile(), true));
    }

    @Test
    void aStoreFileNobodyClaimsIsAHalfState() {
        assertEquals(FAIL_HALF_RESET, decide(fileOnly(), false));
        assertEquals(FAIL_HALF_RESET, decide(fileOnly(), true));
    }

    @Test
    void aCleanInstallGenerates() {
        // a password with no file is the operator choosing what the platform generates under, which
        // is why the feed does not change the cell
        assertEquals(GENERATE, decide(nothing(), false));
        assertEquals(GENERATE, decide(feedOnly(), false));
    }

    @Test
    void aStoreMissingFromAProvisionedInstallIsLost() {
        // generating here would put a second identity beside the one the installation still has
        assertEquals(FAIL_STORE_LOST, decide(nothing(), true));
        assertEquals(FAIL_STORE_LOST, decide(feedOnly(), true));
    }

    private static HarmonySecurityMaterialDecision.StoreAction decide(StoreState state,
                                                                      boolean provisionedEvidence) {
        return HarmonySecurityMaterialDecision.decide(state, provisionedEvidence);
    }

    private static StoreState rowAndFile() {
        return new StoreState(true, false, true);
    }

    private static StoreState rowFeedAndFile() {
        return new StoreState(true, true, true);
    }

    private static StoreState rowOnly() {
        return new StoreState(true, false, false);
    }

    private static StoreState rowAndFeed() {
        return new StoreState(true, true, false);
    }

    private static StoreState feedAndFile() {
        return new StoreState(false, true, true);
    }

    private static StoreState fileOnly() {
        return new StoreState(false, false, true);
    }

    private static StoreState feedOnly() {
        return new StoreState(false, true, false);
    }

    private static StoreState nothing() {
        return new StoreState(false, false, false);
    }

}
