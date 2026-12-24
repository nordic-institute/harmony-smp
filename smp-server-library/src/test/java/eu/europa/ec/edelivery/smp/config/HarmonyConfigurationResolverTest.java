package eu.europa.ec.edelivery.smp.config;

import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver.ResolvedConfiguration;
import eu.europa.ec.edelivery.smp.config.HarmonyConfigurationResolver.ValueParser;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Indexes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyConfigurationResolverTest {

    private static final Map<String, String> INVERSE = Map.of(
            "smp.cluster.enabled", "HARMONY_CLUSTER_ENABLED",
            "smp.instance.name", "HARMONY_INSTANCE_NAME",
            "smp.proxy.port", "HARMONY_PROXY_PORT");

    @TempDir
    Path tempDir;

    @Test
    void operatorEnvironmentWinsOverTheStoreRow() {
        // a resolved start carries the operator's variable and, beside it, the carrier the
        // bootstrap published for the key it feeds
        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(store("smp.cluster.enabled", "false"),
                new HarmonyProvenance(indexed(HarmonyProvenance.OPERATOR_INDEX),
                        Map.of("HARMONY_CLUSTER_ENABLED", "true", "SMP_CLUSTER_ENABLED", "true")),
                tempDir.toFile(), echoParser());

        assertEquals("true", resolved.effectiveRaw().getProperty("smp.cluster.enabled"));
        assertEquals("true", resolved.parsedValues().get("smp.cluster.enabled"));
    }

    @Test
    void theStoreRowWinsOverTheFactoryDefaultWhenNothingFeedsTheProperty() {
        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(store("smp.instance.name", "MyInstance"),
                new HarmonyProvenance(nothingClassified(), Map.of()), tempDir.toFile(), echoParser());

        assertEquals("MyInstance", resolved.effectiveRaw().getProperty("smp.instance.name"));
    }

    @Test
    void theCatalogDefaultBeatsTheFactoryDefaultAndLosesToTheStore() {
        // the catalog default is a distinct source: without a store row it wins, with one it loses
        HarmonyProvenance provenance = new HarmonyProvenance(nothingClassified(),
                Map.of("HARMONY_PROXY_PORT", "8080", "SMP_PROXY_PORT", "8080"));

        assertEquals("8080", HarmonyConfigurationResolver.resolve(new Properties(), provenance, tempDir.toFile(), echoParser())
                .effectiveRaw().getProperty("smp.proxy.port"));
        assertEquals("7070", HarmonyConfigurationResolver.resolve(store("smp.proxy.port", "7070"), provenance, tempDir.toFile(), echoParser())
                .effectiveRaw().getProperty("smp.proxy.port"));
    }

    @Test
    void rawNativeEnvironmentIsPlacedAboveTheStore() {
        // a native spelling the operator declares suppresses the row's catalog default at the
        // bootstrap: the key leaves the default index for the native one and no carrier is
        // published for it, so the JVM meets the raw spelling alone
        Indexes defaultSuppressed = indexedExceptNative(HarmonyProvenance.DEFAULT_INDEX, "smp.instance.name");

        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(store("smp.instance.name", "StoredInstance"),
                new HarmonyProvenance(defaultSuppressed, Map.of("SMP_INSTANCE_NAME", "RawInstance")),
                tempDir.toFile(), echoParser());

        assertEquals("RawInstance", resolved.effectiveRaw().getProperty("smp.instance.name"));
    }

    @Test
    void anInvalidEnvironmentValueFallsThroughToTheStore() {
        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(store("smp.cluster.enabled", "false"),
                new HarmonyProvenance(indexed(HarmonyProvenance.OPERATOR_INDEX),
                        Map.of("HARMONY_CLUSTER_ENABLED", "INVALID", "SMP_CLUSTER_ENABLED", "INVALID")),
                tempDir.toFile(), echoParser());

        assertEquals("false", resolved.effectiveRaw().getProperty("smp.cluster.enabled"));
    }

    @Test
    void anInvalidEnvironmentAndStoreValueFallThroughToTheFactoryDefault() {
        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(store("smp.cluster.enabled", "INVALID"),
                new HarmonyProvenance(indexed(HarmonyProvenance.OPERATOR_INDEX),
                        Map.of("HARMONY_CLUSTER_ENABLED", "INVALID", "SMP_CLUSTER_ENABLED", "INVALID")),
                tempDir.toFile(), echoParser());

        assertEquals(SMPPropertyEnum.SMP_CLUSTER_ENABLED.getDefValue(),
                resolved.effectiveRaw().getProperty("smp.cluster.enabled"));
    }

    @Test
    void everySourceInvalidLeavesTheRawFactoryDefaultAndANullParsedValue() {
        // a catalog or programming error: even the factory default fails to parse. The rebuild must
        // still complete, so the key stays present with its unparsed default
        ValueParser rejectsCluster = (property, rawValue, keyFile) -> {
            if (property == SMPPropertyEnum.ENCRYPTION_FILENAME) {
                return new File(tempDir.toFile(), rawValue);
            }
            if (property == SMPPropertyEnum.SMP_CLUSTER_ENABLED) {
                throw new IllegalArgumentException("rejecting every value for " + property.getProperty());
            }
            return rawValue;
        };

        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(new Properties(),
                new HarmonyProvenance(nothingClassified(), Map.of()), tempDir.toFile(), rejectsCluster);

        assertEquals(SMPPropertyEnum.SMP_CLUSTER_ENABLED.getDefValue(),
                resolved.effectiveRaw().getProperty("smp.cluster.enabled"));
        assertNull(resolved.parsedValues().get("smp.cluster.enabled"));
    }

    @Test
    void aFatalValueAbortsTheRebuildInsteadOfFallingThrough() {
        // a decryption or key failure must never be masked by a lower source: falling through would
        // replace a secret with a default and silently disable whatever depends on it
        ValueParser fatalOnKeystorePassword = (property, rawValue, keyFile) -> {
            if (property == SMPPropertyEnum.ENCRYPTION_FILENAME) {
                return new File(tempDir.toFile(), rawValue);
            }
            if (property == SMPPropertyEnum.KEYSTORE_PASSWORD) {
                throw new HarmonyFatalValueException("cannot decrypt " + property.getProperty(),
                        new IllegalStateException("wrong key"));
            }
            return rawValue;
        };

        HarmonyFatalValueException thrown = assertThrows(HarmonyFatalValueException.class,
                () -> HarmonyConfigurationResolver.resolve(store(SMPPropertyEnum.KEYSTORE_PASSWORD.getProperty(), "ciphertext"),
                        new HarmonyProvenance(nothingClassified(), Map.of()), tempDir.toFile(), fatalOnKeystorePassword));

        assertTrue(thrown.getMessage().contains(SMPPropertyEnum.KEYSTORE_PASSWORD.getProperty()));
    }

    @Test
    void theEncryptionKeyFileIsResolvedFirstAndReachesTheEncryptedProperties() {
        Map<String, File> keyFilePerProperty = new HashMap<>();
        ValueParser recording = (property, rawValue, keyFile) -> {
            if (property == SMPPropertyEnum.ENCRYPTION_FILENAME) {
                return new File(tempDir.toFile(), rawValue);
            }
            keyFilePerProperty.put(property.getProperty(), keyFile);
            return rawValue;
        };

        HarmonyConfigurationResolver.resolve(new Properties(), new HarmonyProvenance(nothingClassified(), Map.of()),
                tempDir.toFile(), recording);

        assertEquals(new File(tempDir.toFile(), SMPPropertyEnum.ENCRYPTION_FILENAME.getDefValue()),
                keyFilePerProperty.get(SMPPropertyEnum.KEYSTORE_PASSWORD.getProperty()));
    }

    @Test
    void everyPropertyIsPresentInTheParsedSnapshotEvenWhenNothingResolved() {
        ResolvedConfiguration resolved = HarmonyConfigurationResolver.resolve(new Properties(),
                new HarmonyProvenance(nothingClassified(), Map.of()), tempDir.toFile(), echoParser());

        assertTrue(resolved.parsedValues().containsKey(SMPPropertyEnum.SMP_INSTANCE_NAME.getProperty()));
        assertEquals(SMPPropertyEnum.SMP_CLUSTER_ENABLED.getDefValue(),
                resolved.parsedValues().get("smp.cluster.enabled"));
    }

    @Test
    void theSingleValueQuestionRidesTheSameLadder() {
        // the boot initializers resolve store coordinates through this before the cache exists
        Properties rows = store("smp.instance.name", "StoredInstance");

        assertEquals("EnvInstance", HarmonyConfigurationResolver.effectiveRawValue(SMPPropertyEnum.SMP_INSTANCE_NAME, rows,
                new HarmonyProvenance(indexed(HarmonyProvenance.OPERATOR_INDEX),
                        Map.of("HARMONY_INSTANCE_NAME", "EnvInstance", "SMP_INSTANCE_NAME", "EnvInstance")),
                "factory"));
        assertEquals("StoredInstance", HarmonyConfigurationResolver.effectiveRawValue(SMPPropertyEnum.SMP_INSTANCE_NAME, rows,
                new HarmonyProvenance(nothingClassified(), Map.of()), "factory"));
    }

    @Test
    void theInitTimeQuestionAndTheRuntimeLadderAgreeOnTheFactoryFloor() {
        // the boot initializers pass the property's own default as the floor, which is what the
        // rebuild falls back to, so one property with no row and no feed answers the same either way
        SMPPropertyEnum property = SMPPropertyEnum.SMP_CLUSTER_ENABLED;
        Properties noRows = new Properties();
        HarmonyProvenance noFeed = new HarmonyProvenance(nothingClassified(), Map.of());

        String initTime = HarmonyConfigurationResolver.effectiveRawValue(property, noRows, noFeed, property.getDefValue());
        Object runtime = HarmonyConfigurationResolver.resolve(noRows, noFeed, tempDir.toFile(), echoParser())
                .parsedValues().get(property.getProperty());

        assertEquals(property.getDefValue(), initTime);
        assertEquals(initTime, runtime);
    }

    @Test
    void theSingleValueQuestionFallsBackToTheCallersFactoryValue() {
        assertEquals("factory", HarmonyConfigurationResolver.effectiveRawValue(SMPPropertyEnum.SMP_INSTANCE_NAME, new Properties(),
                new HarmonyProvenance(nothingClassified(), Map.of()), "factory"));
        assertNull(HarmonyConfigurationResolver.effectiveRawValue(SMPPropertyEnum.SMP_INSTANCE_NAME, new Properties(),
                new HarmonyProvenance(nothingClassified(), Map.of()), null));
    }

    /** Echoes values, builds the key file for the encryption filename, and rejects the literal INVALID. */
    private ValueParser echoParser() {
        return (property, rawValue, keyFile) -> {
            if (property == SMPPropertyEnum.ENCRYPTION_FILENAME) {
                return new File(tempDir.toFile(), rawValue);
            }
            if ("INVALID".equals(rawValue)) {
                throw new IllegalArgumentException("invalid value for " + property.getProperty());
            }
            return rawValue;
        };
    }

    /** Every variable of the inverse surface listed under one index, with the key it feeds. */
    private static Indexes indexed(String index) {
        return indexedExceptNative(index, null);
    }

    /**
     * Every variable of the inverse surface listed under one index with the key it feeds, except
     * the given key, which the native index carries instead.
     */
    private static Indexes indexedExceptNative(String index, String nativeKey) {
        StringBuilder entries = new StringBuilder();
        for (Map.Entry<String, String> row : INVERSE.entrySet()) {
            if (!row.getKey().equals(nativeKey)) {
                entries.append(row.getValue()).append(':').append(row.getKey()).append(' ');
            }
        }
        Map<String, String> indexes = new HashMap<>();
        indexes.put(index, entries.toString());
        if (nativeKey != null) {
            indexes.put(HarmonyProvenance.NATIVE_INDEX, nativeKey);
        }
        return HarmonyProvenance.parseIndexes(indexes);
    }

    /** A completed resolve that published every catalog variable at its default. */
    private static Indexes nothingClassified() {
        return indexed(HarmonyProvenance.DEFAULT_INDEX);
    }

    private static Properties store(String key, String value) {
        Properties properties = new Properties();
        properties.setProperty(key, value);
        return properties;
    }
}
