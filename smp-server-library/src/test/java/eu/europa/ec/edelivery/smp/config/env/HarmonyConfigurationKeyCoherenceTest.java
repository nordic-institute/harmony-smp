package eu.europa.ec.edelivery.smp.config.env;

import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyConfigurationKeyCoherenceTest {

    @Test
    void noTwoConfigurationKeysShareACarrier() {
        Map<String, List<String>> keysByCarrier = new LinkedHashMap<>();
        for (SMPEnvPropertyEnum property : SMPEnvPropertyEnum.values()) {
            recordCarrier(keysByCarrier, property.getProperty());
        }
        for (SMPPropertyEnum property : SMPPropertyEnum.values()) {
            recordCarrier(keysByCarrier, property.getProperty());
        }

        List<String> collisions = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : keysByCarrier.entrySet()) {
            // distinct keys only: the same dotted key declared in both enums is not a collision
            TreeSet<String> distinct = new TreeSet<>(entry.getValue());
            if (distinct.size() > 1) {
                collisions.add(entry.getKey() + " <- " + distinct);
            }
        }

        assertTrue(collisions.isEmpty(),
                "Distinct configuration keys fold to the same carrier, which would misroute published values: "
                        + collisions);
    }

    private static void recordCarrier(Map<String, List<String>> keysByCarrier, String key) {
        if (key == null) {
            return;
        }
        keysByCarrier.computeIfAbsent(HarmonyEnvironmentNames.publishedName(key), carrier -> new ArrayList<>()).add(key);
    }
}
