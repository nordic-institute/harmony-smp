package eu.europa.ec.edelivery.smp.config.env;

import eu.europa.ec.edelivery.smp.config.enums.SMPEnvPropertyEnum;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Verification tooling over a built artifact: checks that every property key the component catalog
 * declares is one this build knows, and that no key is claimed by two rows. The bootstrap applies
 * the translate rows at runtime, so this is the one place the JVM reads the catalog, and it runs
 * only in the artifact suites.
 *
 * <p>A key is known by exact equality with a property of either enum: nothing is folded and
 * nothing is reversed, the catalog carries the key as the application registers it.
 */
public final class HarmonyPublishedCatalogCheck {

    private static final Set<String> KEYS = Collections.unmodifiableSet(keys());

    private HarmonyPublishedCatalogCheck() {
    }

    public static void main(String[] args) {
        Map<String, HarmonyTranslateRow> rows = new HarmonyTranslateReader(Path.of(args[0])).read();
        int declared = 0;
        int known = 0;
        boolean findings = false;
        for (var claim : claimsByKey(rows).entrySet()) {
            String key = claim.getKey();
            List<String> claimants = claim.getValue();
            declared += claimants.size();
            if (!KEYS.contains(key)) {
                for (String row : claimants) {
                    System.out.println(row + " -> " + key + ": unknown key");
                }
                findings = true;
                continue;
            }
            known += claimants.size();
            if (claimants.size() > 1) {
                System.out.println(key + " <- " + String.join(", ", claimants) + ": claimed twice");
                findings = true;
            }
        }
        if (findings) {
            System.exit(1);
        }
        System.out.println("translate keys: " + declared + " declared, " + known + " known");
    }

    /**
     * The rows that declare each key, every occurrence kept: a row that names one key twice
     * claims it twice, which a set of row names would hide.
     */
    static Map<String, List<String>> claimsByKey(Map<String, HarmonyTranslateRow> rows) {
        Map<String, List<String>> claims = new LinkedHashMap<>();
        for (var row : rows.entrySet()) {
            for (String key : row.getValue().propertyKeys(row.getKey())) {
                claims.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row.getKey());
            }
        }
        return claims;
    }

    /** The property keys of both enums, the ones this build registers. */
    static Set<String> keys() {
        Set<String> keys = new LinkedHashSet<>();
        for (SMPEnvPropertyEnum property : SMPEnvPropertyEnum.values()) {
            add(keys, property.getProperty());
        }
        for (SMPPropertyEnum property : SMPPropertyEnum.values()) {
            add(keys, property.getProperty());
        }
        return keys;
    }

    private static void add(Set<String> keys, String key) {
        if (key != null) {
            keys.add(key);
        }
    }
}
