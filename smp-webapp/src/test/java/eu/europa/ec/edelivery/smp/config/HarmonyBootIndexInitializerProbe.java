package eu.europa.ec.edelivery.smp.config;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;

import java.util.Map;

public final class HarmonyBootIndexInitializerProbe {

    private HarmonyBootIndexInitializerProbe() {
    }

    public static void main(String[] arguments) {
        for (int i = 1; i < arguments.length; i++) {
            String[] property = arguments[i].split("=", 2);
            require(property[1].equals(System.getProperty(property[0])), "Missing adversarial JVM property " + property[0]);
        }
        requireAbsentPublication();
        String scenario = arguments[0];
        switch (scenario) {
            case "resolved" -> {
                new HarmonyBootIndexInitializer().onStartup(null);
                HarmonyProvenance published = HarmonyProvenance.requirePublishedBootProvenance();
                Feed feed = published.governingFeed("smp.cluster.enabled").orElseThrow();
                require(feed.channel() == Channel.OPERATOR && feed.aboveStore() && "true".equals(feed.value())
                        && "HARMONY_CLUSTER_ENABLED".equals(feed.variableName()), "Unexpected published operator feed");
                require(Map.of("HARMONY_CLUSTER_ENABLED", "true").equals(published.operatorVariables()), "Unexpected census");
                require(System.getProperty("smp.cluster.enabled") == null, "Initializer seeded a native JVM property");
                require(System.getProperty("SMP_CLUSTER_ENABLED") == null, "Initializer seeded a carrier JVM property");
            }
            case "missing-sentinel" -> {
                requireStartupRefusal();
                requireAbsentPublication();
            }
            default -> throw new AssertionError("Unknown probe scenario " + scenario);
        }
        System.out.println("BOOT_INDEXES_OK:" + scenario);
    }

    private static void requireStartupRefusal() {
        try {
            new HarmonyBootIndexInitializer().onStartup(null);
        } catch (IllegalStateException refusal) {
            require(refusal.getMessage().contains(HarmonyProvenance.RESOLVE_SENTINEL), "Unexpected startup refusal");
            return;
        }
        throw new AssertionError("Initializer accepted a JVM with no resolved environment");
    }

    private static void requireAbsentPublication() {
        try {
            HarmonyProvenance.requirePublishedBootProvenance();
        } catch (IllegalStateException refusal) {
            require(refusal.getMessage().contains(HarmonyProvenance.BOOT_INDEX_INITIALIZER), "Unexpected publication refusal");
            return;
        }
        throw new AssertionError("Unexpected boot publication");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
