package eu.europa.ec.edelivery.smp.config.env;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Indexes;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Publication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.DEFAULT_INDEX;
import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.DERIVED_INDEX;
import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.LEGACY_INDEX;
import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.NATIVE_INDEX;
import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.OPERATOR_INDEX;
import static eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.RESOLVE_SENTINEL;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyBootProvenanceFixture.captureBootProvenance;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyProvenanceTest {

    private static final String CLUSTER_ENABLED = "smp.cluster.enabled";
    private static final String PROXY_PASSWORD = "smp.proxy.password";
    private static final String PROXY_PORT = "smp.proxy.port";
    private static final String PROXY_USER = "smp.proxy.user";
    private static final String SML_ENABLED = "bdmsl.integration.enabled";
    private static final String CAS_CALLBACK = "smp.sso.cas.callback.url";

    /**
     * HARMONY_PROXY_PORT is published under the default class, HARMONY_PROXY_PASSWORD_FILE is the
     * companion surface of a secret delivered as a file, HARMONY_NO_KEY fed no key.
     */
    private static final Map<String, String> STANDARD_INDEXES = Map.of(
            OPERATOR_INDEX, "HARMONY_CLUSTER_ENABLED:" + CLUSTER_ENABLED + " HARMONY_PROXY_PASSWORD_FILE:" + PROXY_PASSWORD + " HARMONY_NO_KEY",
            DERIVED_INDEX, "HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL:" + CAS_CALLBACK,
            LEGACY_INDEX, "SML_ENABLED:HARMONY_SML_ENABLED:" + SML_ENABLED,
            DEFAULT_INDEX, "HARMONY_PROXY_PORT:" + PROXY_PORT);

    @TempDir
    Path tempDir;

    private final Map<String, String> propertiesBeforeTest = new HashMap<>();
    private HarmonyProvenance publishedBeforeTest;

    @BeforeEach
    void setUp() {
        for (String name : List.of(RESOLVE_SENTINEL, OPERATOR_INDEX, DERIVED_INDEX, LEGACY_INDEX, DEFAULT_INDEX, NATIVE_INDEX)) {
            propertiesBeforeTest.put(name, System.getProperty(name));
        }
        publishedBeforeTest = captureBootProvenance();
    }

    @AfterEach
    void restoreTheResolvedEnvironment() {
        propertiesBeforeTest.forEach((name, value) -> {
            if (value == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, value);
            }
        });
        HarmonyProvenance.publishBootProvenance(publishedBeforeTest);
    }

    private static HarmonyProvenance provenance(Map<String, String> indexes, Map<String, String> environment) {
        return new HarmonyProvenance(HarmonyProvenance.parseIndexes(indexes), environment);
    }

    private static HarmonyProvenance provenance(Map<String, String> environment) {
        return provenance(STANDARD_INDEXES, environment);
    }

    @Test
    void parseIndexesRecordsEveryClassByVariableAndEveryFedKeyByKey() {
        Indexes indexes = HarmonyProvenance.parseIndexes(STANDARD_INDEXES);

        assertEquals(Channel.OPERATOR, indexes.byVariable().get("HARMONY_CLUSTER_ENABLED"));
        assertEquals(Channel.OPERATOR, indexes.byVariable().get("HARMONY_NO_KEY"));
        assertEquals(Channel.OPERATOR, indexes.byVariable().get("HARMONY_PROXY_PASSWORD_FILE"));
        assertEquals(Channel.DERIVED, indexes.byVariable().get("HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL"));
        assertEquals(Channel.LEGACY, indexes.byVariable().get("HARMONY_SML_ENABLED"));
        assertEquals(Channel.DEFAULT, indexes.byVariable().get("HARMONY_PROXY_PORT"));
        assertEquals(new Publication("HARMONY_CLUSTER_ENABLED", Channel.OPERATOR, "", "HARMONY_CLUSTER_ENABLED"),
                indexes.byKey().get(CLUSTER_ENABLED));
        // the companion is the surface, the variable it represents is the one it stands for
        assertEquals(new Publication("HARMONY_PROXY_PASSWORD", Channel.OPERATOR, "", "HARMONY_PROXY_PASSWORD_FILE"),
                indexes.byKey().get(PROXY_PASSWORD));
        assertEquals(new Publication("HARMONY_SML_ENABLED", Channel.LEGACY, "SML_ENABLED", "HARMONY_SML_ENABLED"),
                indexes.byKey().get(SML_ENABLED));
        assertEquals(Set.of(CLUSTER_ENABLED, PROXY_PASSWORD, CAS_CALLBACK, SML_ENABLED, PROXY_PORT), indexes.byKey().keySet());
        assertTrue(indexes.nativeKeys().isEmpty());
    }

    @Test
    void parseIndexesToleratesAbsentNullAndBlankIndexes() {
        Map<String, String> indexes = new HashMap<>();
        indexes.put(OPERATOR_INDEX, null);
        indexes.put(DERIVED_INDEX, "  ");
        indexes.put(LEGACY_INDEX, "");

        Indexes parsed = HarmonyProvenance.parseIndexes(indexes);

        assertTrue(parsed.byKey().isEmpty());
        assertTrue(parsed.byVariable().isEmpty());
        assertTrue(parsed.nativeKeys().isEmpty());
    }

    @Test
    void aMultiTargetVariableFeedsEachOfItsKeys() {
        Indexes indexes = HarmonyProvenance.parseIndexes(Map.of(OPERATOR_INDEX, "HARMONY_X:up.multi.one HARMONY_X:up.multi.two"));

        assertEquals("HARMONY_X", indexes.byKey().get("up.multi.one").variable());
        assertEquals("HARMONY_X", indexes.byKey().get("up.multi.two").variable());
        assertEquals(Set.of("HARMONY_X"), indexes.byVariable().keySet());
    }

    /**
     * A name under two classes is a resolve that did not complete its own rules, never a merge to
     * perform here: keeping the operator claim over a derived listing, or the derived one over a
     * default listing, would read as a completed resolve.
     */
    @Test
    void aNameListedUnderTwoClassesRefusesNamingBoth() {
        IllegalStateException operatorAndDerived = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(OPERATOR_INDEX, "HARMONY_X:k.a", DERIVED_INDEX, "HARMONY_X:k.b")));
        assertTrue(operatorAndDerived.getMessage().contains(OPERATOR_INDEX + " HARMONY_X:k.a"), operatorAndDerived.getMessage());
        assertTrue(operatorAndDerived.getMessage().contains(DERIVED_INDEX + " HARMONY_X:k.b"), operatorAndDerived.getMessage());
        assertTrue(operatorAndDerived.getMessage().endsWith("refusing to start"));

        IllegalStateException derivedAndDefault = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(DERIVED_INDEX, "HARMONY_X:k.a", DEFAULT_INDEX, "HARMONY_X:k.b")));
        assertTrue(derivedAndDefault.getMessage().contains("HARMONY_X under two classes"), derivedAndDefault.getMessage());
    }

    /**
     * A key claimed twice has no single feed: the bare variable beside its companion for one key,
     * two variables for one key across the classes, and a native declaration beside a publication
     * all refuse by naming both entries.
     */
    @Test
    void aKeyClaimedTwiceRefusesNamingTheEntries() {
        IllegalStateException variableAndCompanion = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(OPERATOR_INDEX,
                        "HARMONY_PROXY_PASSWORD:" + PROXY_PASSWORD + " HARMONY_PROXY_PASSWORD_FILE:" + PROXY_PASSWORD)));
        assertTrue(variableAndCompanion.getMessage().contains("claim the property key " + PROXY_PASSWORD + " twice"),
                variableAndCompanion.getMessage());
        assertTrue(variableAndCompanion.getMessage().contains(OPERATOR_INDEX + " HARMONY_PROXY_PASSWORD_FILE:" + PROXY_PASSWORD),
                variableAndCompanion.getMessage());

        IllegalStateException acrossClasses = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(OPERATOR_INDEX, "HARMONY_X:k.a", DERIVED_INDEX, "HARMONY_Y:k.a")));
        assertTrue(acrossClasses.getMessage().contains(DERIVED_INDEX + " HARMONY_Y:k.a"), acrossClasses.getMessage());

        // the identical entry twice, which a merge by name would collapse into one claim
        IllegalStateException repeated = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(OPERATOR_INDEX, "HARMONY_X:k.a HARMONY_X:k.a")));
        assertTrue(repeated.getMessage().contains("claim the property key k.a twice"), repeated.getMessage());

        IllegalStateException nativeAndPublished = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(DEFAULT_INDEX, "HARMONY_PROXY_PORT:" + PROXY_PORT, NATIVE_INDEX, PROXY_PORT)));
        assertTrue(nativeAndPublished.getMessage().contains(NATIVE_INDEX + " " + PROXY_PORT), nativeAndPublished.getMessage());
        assertTrue(nativeAndPublished.getMessage().endsWith("refusing to start"));
    }

    @Test
    void parseIndexesRefusesAMalformedEntry() {
        for (String legacy : List.of("HARMONY_SML_ENABLED", ":HARMONY_SML_ENABLED", "SML_ENABLED:",
                "SML_ENABLED:HARMONY_SML_ENABLED:", "A:B:C:D")) {
            assertThrows(IllegalStateException.class, () -> HarmonyProvenance.parseIndexes(Map.of(LEGACY_INDEX, legacy)));
        }
        for (String single : List.of(":k.a", "HARMONY_X:", "HARMONY_X:k.a:EXTRA")) {
            for (String index : List.of(OPERATOR_INDEX, DERIVED_INDEX, DEFAULT_INDEX)) {
                assertThrows(IllegalStateException.class, () -> HarmonyProvenance.parseIndexes(Map.of(index, single)));
            }
        }
        // a catalog default is published for a key or not at all: the default index carries no
        // bare name, resolve never emits one, and an entry without its destination is malformed
        IllegalStateException bareDefault = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(DEFAULT_INDEX, "HARMONY_PROXY_PORT")));
        assertTrue(bareDefault.getMessage().contains(DEFAULT_INDEX + " has a malformed entry 'HARMONY_PROXY_PORT'"), bareDefault.getMessage());
        assertTrue(bareDefault.getMessage().contains("expected NAME:key"), bareDefault.getMessage());
        // the native index carries keys alone
        IllegalStateException nativeWithColon = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.parseIndexes(Map.of(NATIVE_INDEX, "HARMONY_X:k.a")));
        assertTrue(nativeWithColon.getMessage().contains("expected a bare property key"), nativeWithColon.getMessage());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "1")
    void fromIndexesRefusesWithoutTheEnvironmentSentinelEvenWhenAJvmPropertySuppliesIt(String jvmSentinel) {
        if (jvmSentinel == null) {
            System.clearProperty(RESOLVE_SENTINEL);
        } else {
            System.setProperty(RESOLVE_SENTINEL, jvmSentinel);
        }

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> HarmonyProvenance.fromIndexes(Map.of(OPERATOR_INDEX, "HARMONY_X:k.a")));

        assertTrue(refusal.getMessage().contains(HarmonyProvenance.RESOLVE_SENTINEL));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", ""})
    void fromIndexesReadsTheSentinelAndTheFiveIndexesFromTheEnvironment(String sentinel) {
        for (String index : List.of(OPERATOR_INDEX, DERIVED_INDEX, LEGACY_INDEX, DEFAULT_INDEX, NATIVE_INDEX)) {
            System.setProperty(index, "invalid:entry:with:too:many:parts");
        }
        Map<String, String> environment = new HashMap<>(Map.of(
                RESOLVE_SENTINEL, sentinel,
                OPERATOR_INDEX, "HARMONY_CLUSTER_ENABLED:" + CLUSTER_ENABLED,
                DERIVED_INDEX, "HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL:" + CAS_CALLBACK,
                LEGACY_INDEX, "SML_ENABLED:HARMONY_SML_ENABLED:" + SML_ENABLED,
                DEFAULT_INDEX, "HARMONY_PROXY_PORT:" + PROXY_PORT,
                NATIVE_INDEX, PROXY_USER));
        environment.putAll(Map.of("HARMONY_CLUSTER_ENABLED", "true", "SMP_CLUSTER_ENABLED", "true",
                "HARMONY_SML_ENABLED", "false", "BDMSL_INTEGRATION_ENABLED", "false",
                "HARMONY_PROXY_PORT", "8080", "SMP_PROXY_PORT", "8080", "SMP_PROXY_USER", "native-user"));
        environment.put("HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL", "https://callback.example.org");
        environment.put("SMP_SSO_CAS_CALLBACK_URL", "https://callback.example.org");

        HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(environment);

        assertEquals(Channel.OPERATOR, provenance.governingFeed(CLUSTER_ENABLED).orElseThrow().channel());
        assertTrue(provenance.governingFeed(CLUSTER_ENABLED).orElseThrow().aboveStore());
        assertEquals(Channel.DERIVED, provenance.governingFeed(CAS_CALLBACK).orElseThrow().channel());
        assertEquals("SML_ENABLED", provenance.governingFeed(SML_ENABLED).orElseThrow().variableName());
        assertEquals(Channel.DEFAULT, provenance.governingFeed(PROXY_PORT).orElseThrow().channel());
        assertFalse(provenance.governingFeed(PROXY_PORT).orElseThrow().aboveStore());
        assertEquals(Channel.RAW, provenance.governingFeed(PROXY_USER).orElseThrow().channel());
        assertEquals(Map.of("HARMONY_CLUSTER_ENABLED", "true", "HARMONY_SML_ENABLED", "false"),
                provenance.operatorVariables());
        // A native claim on a published key must still refuse when both arrive through the environment.
        environment.put(NATIVE_INDEX, PROXY_USER + " " + PROXY_PORT);
        IllegalStateException refusal = assertThrows(IllegalStateException.class, () -> HarmonyProvenance.fromIndexes(environment));
        assertTrue(refusal.getMessage().contains(NATIVE_INDEX + " " + PROXY_PORT), refusal.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {OPERATOR_INDEX, DERIVED_INDEX, LEGACY_INDEX, DEFAULT_INDEX, NATIVE_INDEX})
    void fromIndexesIgnoresAJvmIndexWhenTheEnvironmentIndexIsAbsentOrEmpty(String index) {
        System.setProperty(index, "invalid:entry:with:too:many:parts");
        for (Map<String, String> environment : List.of(Map.of(RESOLVE_SENTINEL, "1"),
                Map.of(RESOLVE_SENTINEL, "1", index, ""))) {
            HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(environment);
            assertTrue(provenance.operatorVariables().isEmpty());
            assertNull(provenance.classificationOf("HARMONY_CLUSTER_ENABLED"));
            assertTrue(provenance.governingFeed(CLUSTER_ENABLED).isEmpty());
        }
    }

    @Test
    void operatorFeedLocksAndNamesTheHarmonyVariable() {
        Feed feed = provenance(Map.of("HARMONY_CLUSTER_ENABLED", "true", "SMP_CLUSTER_ENABLED", "true"))
                .governingFeed(CLUSTER_ENABLED).orElseThrow();

        assertEquals(Channel.OPERATOR, feed.channel());
        assertEquals("HARMONY_CLUSTER_ENABLED", feed.variableName());
        assertEquals("true", feed.value());
        assertTrue(feed.aboveStore());
        assertFalse(feed.belowStore());
    }

    @Test
    void legacyFeedNamesTheDeprecatedAlias() {
        Feed feed = provenance(Map.of("HARMONY_SML_ENABLED", "true", "BDMSL_INTEGRATION_ENABLED", "true"))
                .governingFeed(SML_ENABLED).orElseThrow();

        assertEquals(Channel.LEGACY, feed.channel());
        // the message names the deprecated variable the operator set, not the HARMONY_* name
        assertEquals("SML_ENABLED", feed.variableName());
        assertTrue(feed.aboveStore());
    }

    @Test
    void derivedFeedLocks() {
        // a computed value overrides the store on every boot, so the console renders it read-only too
        String url = "https://smp.example.org/ui/public/rest/security/cas";
        Feed feed = provenance(Map.of("HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL", url, "SMP_SSO_CAS_CALLBACK_URL", url))
                .governingFeed(CAS_CALLBACK).orElseThrow();

        assertEquals(Channel.DERIVED, feed.channel());
        assertEquals(url, feed.value());
        assertTrue(feed.aboveStore());
    }

    @Test
    void catalogDefaultFeedSitsBelowTheStoreAndNeverLocks() {
        // the bootstrap published the variable at its default and the carrier beside it: the same
        // spelling an operator could use natively is the curated channel here, because the index
        // says so
        Feed feed = provenance(Map.of("HARMONY_PROXY_PORT", "8080", "SMP_PROXY_PORT", "8080"))
                .governingFeed(PROXY_PORT).orElseThrow();

        assertEquals(Channel.DEFAULT, feed.channel());
        assertEquals("HARMONY_PROXY_PORT", feed.variableName());
        assertEquals("8080", feed.value());
        assertTrue(feed.belowStore());
        assertFalse(feed.aboveStore());
        // a default whose carrier the bootstrap did not publish, or whose variable is absent, feeds nothing
        assertTrue(provenance(Map.of("HARMONY_PROXY_PORT", "8080")).governingFeed(PROXY_PORT).isEmpty());
        assertTrue(provenance(Map.of("SMP_PROXY_PORT", "8080")).governingFeed(PROXY_PORT).isEmpty());
    }

    @Test
    void anEmptyPublishedDefaultIsAFeedCarryingTheEmptyValue() {
        Feed feed = provenance(Map.of("HARMONY_PROXY_PORT", "", "SMP_PROXY_PORT", "")).governingFeed(PROXY_PORT).orElseThrow();

        assertEquals(Channel.DEFAULT, feed.channel());
        assertEquals("", feed.value());
    }

    @Test
    void rawNativeEnvironmentLocksAndNamesTheSpellingItMatched() {
        // smp.proxy.user is in no index, so every spelling the upstream reader resolves is raw
        for (String spelling : List.of("SMP_PROXY_USER", "smp_proxy_user", PROXY_USER)) {
            Feed feed = provenance(Map.of(spelling, "raw-user")).governingFeed(PROXY_USER).orElseThrow();

            assertEquals(Channel.RAW, feed.channel());
            assertEquals(spelling, feed.variableName());
            assertEquals("raw-user", feed.value());
            assertTrue(feed.aboveStore());
        }
    }

    /**
     * A native spelling suppressed the catalog default at resolve: the native index carries the key,
     * the bootstrap published nothing under it, and the native variable is the feed above the store,
     * named by the spelling that carries it. A raw value is never wrapped, whatever the property.
     */
    @Test
    void aNativelyDeclaredKeyAnswersRawNamingTheSpelling() {
        Map<String, String> indexes = Map.of(NATIVE_INDEX, PROXY_PORT + " " + PROXY_PASSWORD);
        HarmonyProvenance provenance = provenance(indexes, Map.of("SMP_PROXY_PORT", "9090", "smp.proxy.password", "{DEC}{raw-secret}"));

        Feed port = provenance.governingFeed(PROXY_PORT).orElseThrow();
        assertEquals(Channel.RAW, port.channel());
        assertEquals("SMP_PROXY_PORT", port.variableName());
        assertEquals("9090", port.value());
        assertTrue(port.aboveStore());
        assertEquals("{DEC}{raw-secret}", provenance.governingFeed(PROXY_PASSWORD).orElseThrow().value());
    }

    @Test
    void operatorOutranksRaw() {
        Feed feed = provenance(Map.of("HARMONY_CLUSTER_ENABLED", "true", "SMP_CLUSTER_ENABLED", "true",
                CLUSTER_ENABLED, "false")).governingFeed(CLUSTER_ENABLED).orElseThrow();

        assertEquals(Channel.OPERATOR, feed.channel());
        assertEquals("true", feed.value());
    }

    /**
     * A key resolve recorded a feed for is never read raw: a variable listed with the key but
     * absent from the environment feeds nothing, and a raw spelling of the key does not step in.
     */
    @Test
    void aClassifiedButAbsentVariableIsNotAFeedAndNoRawSpellingStepsIn() {
        assertTrue(provenance(Map.of()).governingFeed(CLUSTER_ENABLED).isEmpty());
        assertTrue(provenance(Map.of("SMP_CLUSTER_ENABLED", "stale", CLUSTER_ENABLED, "raw")).governingFeed(CLUSTER_ENABLED).isEmpty());
    }

    @Test
    void aClassifiedVariableWhosePublicationIsMissingIsNotAFeed() {
        // the variable is present and the index names the key it fed, but no carrier was published
        // (a transform kind met an empty value): the property falls through instead of locking
        assertTrue(provenance(Map.of("HARMONY_CLUSTER_ENABLED", "")).governingFeed(CLUSTER_ENABLED).isEmpty());
        // a bare entry fed no key: the variable's presence governs nothing
        assertTrue(provenance(Map.of(OPERATOR_INDEX, "HARMONY_CLUSTER_ENABLED"), Map.of("HARMONY_CLUSTER_ENABLED", "true"))
                .governingFeed(CLUSTER_ENABLED).isEmpty());
    }

    @Test
    void aKeyOutsideTheIndexesHasNoFeed() {
        assertTrue(provenance(Map.of()).governingFeed("a.key.with.no.catalog.row").isEmpty());
    }

    @Test
    void operatorControlledChannelsExcludeDerivedAndDefault() {
        assertTrue(HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(Channel.OPERATOR));
        assertTrue(HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(Channel.LEGACY));
        assertTrue(HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(Channel.RAW));
        assertFalse(HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(Channel.DERIVED));
        assertFalse(HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(Channel.DEFAULT));
    }

    @Test
    void operatorVariablesEnumeratesOperatorAndLegacyUnderCanonicalNames() {
        Map<String, String> environment = Map.of(
                "HARMONY_CLUSTER_ENABLED", "true",                   // operator, in
                "HARMONY_SML_ENABLED", "false",                      // legacy, in, under its canonical name
                "HARMONY_AUTH_CONSOLE_SSO_CAS_CALLBACK_URL", "https://smp.example.org/ui/public/rest/security/cas",  // derived, out (platform-set)
                "HARMONY_PROXY_PORT", "8080",                        // default class, out (below the store)
                "SMP_PROXY_PORT", "9090");                           // a raw upstream name, out

        assertEquals(Map.of("HARMONY_CLUSTER_ENABLED", "true", "HARMONY_SML_ENABLED", "false"),
                provenance(environment).operatorVariables());
    }

    @Test
    void operatorVariablesSkipsClassifiedButAbsentNames() {
        assertTrue(provenance(Map.of()).operatorVariables().isEmpty());
    }

    /**
     * The one envelope site: a secret of an encrypted property delivered as a file is opened
     * once, and the feed carries the cleartext envelope the application's reader expects, exactly
     * as the bare variable's published carrier does.
     */
    @Test
    void aCompanionFedSecretIsOpenedOnceAndWrappedForAnEncryptedProperty() throws IOException {
        Path pointer = writeFile("proxy-password", "s3cret\n");
        HarmonyProvenance provenance = provenance(Map.of("HARMONY_PROXY_PASSWORD_FILE", pointer.toString()));

        Feed feed = provenance.governingFeed(PROXY_PASSWORD).orElseThrow();
        Files.writeString(pointer, "changed-after-the-first-read", StandardCharsets.UTF_8);

        assertEquals(Channel.OPERATOR, feed.channel());
        // the operator has to remove the form they set, which is the companion
        assertEquals("HARMONY_PROXY_PASSWORD_FILE", feed.variableName());
        assertEquals(SecurityUtils.DECRYPTED_TOKEN_PREFIX + "s3cret}", feed.value());
        assertEquals(feed.value(), provenance.governingFeed(PROXY_PASSWORD).orElseThrow().value());
    }

    @Test
    void bareAndCompanionFormsOfAnEncryptedPropertyConvergeOnTheEnvelope() throws IOException {
        Path pointer = writeFile("proxy-password", "s3cret");
        Map<String, String> bareIndexes = Map.of(OPERATOR_INDEX, "HARMONY_PROXY_PASSWORD:" + PROXY_PASSWORD);
        HarmonyProvenance bare = provenance(bareIndexes, Map.of("HARMONY_PROXY_PASSWORD", "s3cret", "SMP_PROXY_PASSWORD", "s3cret"));
        HarmonyProvenance companion = provenance(Map.of("HARMONY_PROXY_PASSWORD_FILE", pointer.toString()));

        assertEquals(SecurityUtils.DECRYPTED_TOKEN_PREFIX + "s3cret}", bare.governingFeed(PROXY_PASSWORD).orElseThrow().value());
        assertEquals(bare.governingFeed(PROXY_PASSWORD).orElseThrow().value(),
                companion.governingFeed(PROXY_PASSWORD).orElseThrow().value());
        // a value already carrying the application's own markers is wrapped like any other content
        HarmonyProvenance preEncrypted = provenance(bareIndexes,
                Map.of("HARMONY_PROXY_PASSWORD", "{ENC}cipher", "SMP_PROXY_PASSWORD", "{ENC}cipher"));
        assertEquals(SecurityUtils.DECRYPTED_TOKEN_PREFIX + "{ENC}cipher}", preEncrypted.governingFeed(PROXY_PASSWORD).orElseThrow().value());
    }

    @Test
    void anEmptySecretIsCarriedUnwrappedInBothForms() throws IOException {
        Path blank = writeFile("proxy-password", "\n");
        HarmonyProvenance bare = provenance(Map.of(OPERATOR_INDEX, "HARMONY_PROXY_PASSWORD:" + PROXY_PASSWORD),
                Map.of("HARMONY_PROXY_PASSWORD", "", "SMP_PROXY_PASSWORD", ""));
        HarmonyProvenance companion = provenance(Map.of("HARMONY_PROXY_PASSWORD_FILE", blank.toString()));

        assertEquals("", bare.governingFeed(PROXY_PASSWORD).orElseThrow().value());
        assertEquals("", companion.governingFeed(PROXY_PASSWORD).orElseThrow().value());
    }

    @Test
    void aCompanionFedValueOfAnOrdinaryPropertyIsCarriedVerbatim() throws IOException {
        Path pointer = writeFile("cluster", "true\n");

        Feed feed = provenance(Map.of(OPERATOR_INDEX, "HARMONY_CLUSTER_ENABLED_FILE:" + CLUSTER_ENABLED),
                Map.of("HARMONY_CLUSTER_ENABLED_FILE", pointer.toString()))
                .governingFeed(CLUSTER_ENABLED).orElseThrow();

        assertEquals("true", feed.value());
    }

    @Test
    void aCompanionPointingNowhereRefuses() {
        HarmonyProvenance provenance = provenance(Map.of("HARMONY_PROXY_PASSWORD_FILE",
                tempDir.resolve("absent").toString()));

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> provenance.governingFeed(PROXY_PASSWORD));

        assertTrue(refusal.getMessage().contains("HARMONY_PROXY_PASSWORD_FILE"));
    }

    @Test
    void theCensusListsTheCompanionWithThePathItCarries() {
        Map<String, String> variables = provenance(Map.of("HARMONY_PROXY_PASSWORD_FILE", "/run/secrets/proxy"))
                .operatorVariables();

        assertEquals(Map.of("HARMONY_PROXY_PASSWORD_FILE", "/run/secrets/proxy"), variables);
    }

    @Test
    void theBootSlotCarriesThePublishedProvenanceAcrossThePreContextBoundary() {
        HarmonyProvenance published = provenance(Map.of());

        HarmonyProvenance.publishBootProvenance(published);

        assertSame(published, HarmonyProvenance.requirePublishedBootProvenance());
    }

    @Test
    void aJvmWhereTheInitializerDidNotRunRefusesNamingIt() {
        HarmonyProvenance.publishBootProvenance(null);

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                HarmonyProvenance::requirePublishedBootProvenance);
        assertTrue(refusal.getMessage().contains(HarmonyProvenance.BOOT_INDEX_INITIALIZER));
    }

    /** A feed can carry a secret, so its representation says whether the value is there, never what. */
    @Test
    void aFeedNeverRendersItsValue() {
        assertFalse(new Feed(Channel.OPERATOR, "HARMONY_KEYSTORE_PASSWORD", "the-secret-value")
                .toString().contains("the-secret-value"));
    }

    @Test
    void classificationOfIsThePlainLookupWithTheFileCompanionFallback() {
        HarmonyProvenance provenance = provenance(Map.of());

        assertEquals(Channel.OPERATOR, provenance.classificationOf("HARMONY_PROXY_PASSWORD"));
        assertEquals(Channel.OPERATOR, provenance.classificationOf("HARMONY_PROXY_PASSWORD_FILE"));
        assertEquals(Channel.LEGACY, provenance.classificationOf("HARMONY_SML_ENABLED"));
        assertNull(provenance.classificationOf("HARMONY_UNLISTED"));
    }

    private Path writeFile(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }
}
