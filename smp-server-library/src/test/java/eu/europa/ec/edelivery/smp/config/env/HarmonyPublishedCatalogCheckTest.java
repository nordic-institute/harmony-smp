package eu.europa.ec.edelivery.smp.config.env;

import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyPublishedCatalogCheckTest {

    @Test
    void aKeyIsKnownByExactEqualityWithEitherEnum() {
        Set<String> keys = HarmonyPublishedCatalogCheck.keys();

        assertTrue(keys.contains(SMPPropertyEnum.SMP_CLUSTER_ENABLED.getProperty()));
        assertTrue(keys.contains(SMPEnvPropertyEnum.SECURITY_FOLDER.getProperty()));
        assertFalse(keys.contains("SMP_CLUSTER_ENABLED"));
        assertFalse(keys.contains("no.such.key"));
    }

    /**
     * A row that names one key twice claims it twice: the claims keep every occurrence, so the
     * repeat inside one row is found like a repeat across two rows.
     */
    @Test
    void aKeyARowNamesTwiceIsClaimedTwice() {
        Map<String, List<String>> claims = HarmonyPublishedCatalogCheck.claimsByKey(Map.of(
                "HARMONY_X", new HarmonyTranslateRow("MultiTarget key.a key.a"),
                "HARMONY_Y", new HarmonyTranslateRow("Direct key.b")));

        assertEquals(List.of("HARMONY_X", "HARMONY_X"), claims.get("key.a"));
        assertEquals(List.of("HARMONY_Y"), claims.get("key.b"));
    }
}
