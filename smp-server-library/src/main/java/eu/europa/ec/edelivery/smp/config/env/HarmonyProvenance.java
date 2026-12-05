package eu.europa.ec.edelivery.smp.config.env;

import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The boot snapshot of operator provenance: for any SMP property key, the single highest
 * environment feed that governs it, which is what places the value on the ladder and what makes the
 * admin UI show the property read-only. The feed never comes from the store: a stored row is the
 * UI-ownership signal, env presence is the lock signal, and provenance is computed here from the boot
 * environment and the resolve class indexes.
 *
 * <p>The resolve class indexes are the environment variables through which {@code harmony-env resolve}
 * publishes what it settled. An index entry asserts a feed resolve settled whose surface exists when
 * resolve ends, or a declaration resolve classified. {@code HARMONY_CLASS_OPERATOR} and
 * {@code HARMONY_CLASS_DERIVED} carry space-separated entries: {@code NAME:key} for every property
 * key the variable fed, the key spelled exactly as the application registers it, and the bare
 * {@code NAME} for a variable that fed no key. {@code HARMONY_CLASS_LEGACY} carries
 * {@code OLD:NEW:key} and bare {@code OLD:NEW} entries naming the deprecated alias that fed each
 * renamed variable. {@code HARMONY_CLASS_DEFAULT} carries {@code NAME:key} entries only: a catalog
 * default is published for a key or not at all. {@code HARMONY_CLASS_NATIVE} carries the keys the
 * operator declared natively, under which the bootstrap published nothing. {@code HARMONY_RESOLVE_DONE=1}
 * marks a completed resolve. The indexes hold names only, never values. The bootstrap publishes each
 * fed key's value under its carrier, the upper underscore fold of the key
 * ({@link HarmonyEnvironmentNames#publishedName}), and a secret delivered as a file keeps its
 * {@code _FILE} companion as the surface the index names. The channel is given by index membership,
 * never by value comparison, because the operator-sets-the-default-value edge would silently break the
 * lock.
 *
 * <p>{@link #fromIndexes} demands the sentinel when building the boot snapshot: without it, no
 * resolve ran and the whole operator surface would be silently dropped. A manual start reports
 * that missing resolution as its cause.
 *
 * <p>The ladder, highest first: operator, legacy, raw or derived environment above the store, then the
 * UI store row (owned by the caller), then the catalog default below the store, then the factory
 * default (owned by the caller). {@link #governingFeed} returns the single highest environment feed:
 * each source masks the ones below, so a caller never needs the above-store and below-store feed at
 * once.
 */
public final class HarmonyProvenance {

    public static final String OPERATOR_INDEX = "HARMONY_CLASS_OPERATOR";
    public static final String DERIVED_INDEX = "HARMONY_CLASS_DERIVED";
    public static final String LEGACY_INDEX = "HARMONY_CLASS_LEGACY";
    public static final String DEFAULT_INDEX = "HARMONY_CLASS_DEFAULT";
    public static final String NATIVE_INDEX = "HARMONY_CLASS_NATIVE";
    public static final String RESOLVE_SENTINEL = "HARMONY_RESOLVE_DONE";

    /**
     * The WAR initializer that publishes the boot provenance, named by its simple name because it
     * lives in the web application, outside this library: it is what a refusal tells the operator
     * never ran.
     */
    public static final String BOOT_INDEX_INITIALIZER = "HarmonyBootIndexInitializer";

    /**
     * The provenance the WAR initializer published before the Spring context existed, consumed by
     * the boot orchestration, which is the only channel across that boundary (the
     * {@code SMPEnvironmentProperties.getInstance} precedent). It is written once per JVM by the
     * initializer.
     */
    private static volatile HarmonyProvenance bootProvenance;

    /** Which channel a property key's effective environment value comes from. */
    public enum Channel {
        /** HARMONY_* operator value, locks the UI. */
        OPERATOR,
        /** HARMONY_* fed through a deprecated alias of the previous major version, locks the UI. */
        LEGACY,
        /**
         * Raw native OS environment variable matching the property key, locks the UI. A JVM
         * {@code -D} system property using the key is not a provenance channel: it is not part of
         * the supported operator surface and is not classified here.
         */
        RAW,
        /** Platform-computed value (harmony-env resolve), rides above the store, read-only. */
        DERIVED,
        /** The catalog default the bootstrap published, below the store, never locks. */
        DEFAULT
    }

    /**
     * The channels an operator controls directly. {@link Channel#DEFAULT} sits below the store and
     * shadows nothing.
     *
     * <p>{@link Channel#DERIVED} is deliberately outside this set even though it does lock the console.
     * A derived value is computed by the platform rather than chosen by an operator, and the row it
     * shadows can be the only durable custody of a secret the operator uploaded through the console.
     * The console stays coherent because a locked property offers no reset either.
     */
    public static final Set<Channel> OPERATOR_CONTROLLED_CHANNELS =
            Collections.unmodifiableSet(EnumSet.of(Channel.OPERATOR, Channel.LEGACY, Channel.RAW));

    /** Catalog variables explicitly declared by the operator, including deprecated aliases. */
    public static final Set<Channel> CATALOG_DECLARATION_CHANNELS =
            Collections.unmodifiableSet(EnumSet.of(Channel.OPERATOR, Channel.LEGACY));

    /** A resolved feed: the channel, the variable the lock message names, and the value it carries. */
    public record Feed(Channel channel, String variableName, String value) {

        /** Operator, legacy, raw and derived win above the store and override the DB row. */
        public boolean aboveStore() {
            return channel != Channel.DEFAULT;
        }

        /** The catalog default sits below the store: it loses to a DB row and beats the factory default. */
        public boolean belowStore() {
            return channel == Channel.DEFAULT;
        }

        /**
         * Says whether the value is there, never what it is: a feed can carry a secret, and the
         * synthesized representation would hand it to whatever prints the record.
         */
        @Override
        public String toString() {
            return "Feed[channel=" + channel + ", variableName=" + variableName
                    + ", value=" + (value == null ? "not set" : "set") + "]";
        }
    }

    /**
     * The feed resolve settled for one property key: the HARMONY variable that fed it, under which
     * channel, the deprecated alias for a legacy feed (empty otherwise), and the surface the index
     * names, which is the variable itself or its {@code _FILE} companion when the value was
     * delivered as a file. The companion represents the variable: it decides the feed's existence,
     * and it is the name a lock message must give the operator, because it is the one they have to
     * remove.
     */
    public record Publication(String variable, Channel channel, String legacyAlias, String surface) {

        /** Whether the value travels as a file the companion names, never under the carrier. */
        public boolean companionFed() {
            return !surface.equals(variable);
        }

        /** The name the lock message gives: the deprecated alias the operator set, else the surface. */
        public String lockVariable() {
            return channel == Channel.LEGACY && !legacyAlias.isEmpty() ? legacyAlias : surface;
        }
    }

    /**
     * The five indexes, parsed and validated once: the publications by property key, the
     * classifications by indexed HARMONY name, and the keys the operator declared natively.
     */
    public record Indexes(Map<String, Publication> byKey, Map<String, Channel> byVariable,
                          Set<String> nativeKeys) {

        public Indexes {
            byKey = Collections.unmodifiableMap(new LinkedHashMap<>(byKey));
            byVariable = Collections.unmodifiableMap(new LinkedHashMap<>(byVariable));
            nativeKeys = Collections.unmodifiableSet(new LinkedHashSet<>(nativeKeys));
        }
    }

    private final Indexes indexes;
    private final Map<String, String> environment;
    private final HarmonyEnvironmentSecret secrets;

    /** The companion-fed keys opened so far, each file read once per JVM and the value kept here only. */
    private final Map<String, String> openedCompanions = new ConcurrentHashMap<>();

    /**
     * @param indexes     the parsed resolve class indexes
     * @param environment the process environment: the HARMONY_* variables, the carriers the
     *                    bootstrap published and the raw spellings
     */
    public HarmonyProvenance(Indexes indexes, Map<String, String> environment) {
        this.indexes = indexes;
        this.environment = snapshot(environment);
        this.secrets = new HarmonyEnvironmentSecret(this.environment::get);
    }

    /**
     * The boot snapshot over a resolved environment: the sentinel is demanded first, then the five
     * class indexes are parsed. The indexes and the sentinel are read only from that environment.
     *
     * @param environment the resolved environment, {@code System.getenv()} on every supported start path
     * @throws IllegalStateException when no resolve ran
     */
    public static HarmonyProvenance fromIndexes(Map<String, String> environment) {
        requireResolveRan(environment);
        return new HarmonyProvenance(parseIndexes(environment), environment);
    }

    /** Publishes the pre-context snapshot for the boot orchestration to consume. */
    public static void publishBootProvenance(HarmonyProvenance provenance) {
        bootProvenance = provenance;
    }

    /**
     * The published pre-context snapshot, refusing when there is none: the initializer is the one
     * publisher, and a JVM it did not run in would otherwise silently drop the whole operator
     * configuration.
     *
     * @throws IllegalStateException when no boot provenance was published
     */
    public static HarmonyProvenance requirePublishedBootProvenance() {
        HarmonyProvenance published = bootProvenance;
        if (published == null) {
            throw new IllegalStateException("No boot provenance was published: " + BOOT_INDEX_INITIALIZER
                    + " reads the resolved Harmony environment before the application context exists and did"
                    + " not run in this JVM. The supported start paths (the container entrypoint and the"
                    + " systemd service unit) deploy the web application on Tomcat, where it runs first");
        }
        return published;
    }

    /**
     * Parses the five indexes out of the given environment (an absent or blank index is empty) and
     * refuses, on the raw entries and before any grouping, what no completed resolve publishes: a
     * key claimed by two entries, the native index included, or a HARMONY name listed under two
     * classes. A malformed entry is a platform bug that fails fast too.
     */
    public static Indexes parseIndexes(Map<String, String> environment) {
        return new IndexParser().parseIndexes(environment);
    }

    private static final class IndexParser {
        private final Map<String, Publication> byKey = new LinkedHashMap<>();
        private final Map<String, Channel> byVariable = new LinkedHashMap<>();
        private final Map<String, String> claimedBy = new LinkedHashMap<>();
        private final Map<String, String> classifiedBy = new LinkedHashMap<>();

        private Indexes parseIndexes(Map<String, String> environment) {
            Set<String> nativeKeys = new LinkedHashSet<>();
            for (String entry : tokens(environment.get(OPERATOR_INDEX))) {
                record(OPERATOR_INDEX, entry, parts(OPERATOR_INDEX, entry, 1, true), Channel.OPERATOR);
            }
            for (String entry : tokens(environment.get(DERIVED_INDEX))) {
                record(DERIVED_INDEX, entry, parts(DERIVED_INDEX, entry, 1, true), Channel.DERIVED);
            }
            for (String entry : tokens(environment.get(LEGACY_INDEX))) {
                record(LEGACY_INDEX, entry, parts(LEGACY_INDEX, entry, 2, true), Channel.LEGACY);
            }
            for (String entry : tokens(environment.get(DEFAULT_INDEX))) {
                record(DEFAULT_INDEX, entry, parts(DEFAULT_INDEX, entry, 1, false), Channel.DEFAULT);
            }
            for (String key : tokens(environment.get(NATIVE_INDEX))) {
                if (key.contains(":")) {
                    throw new IllegalStateException("Harmony class index " + NATIVE_INDEX + " has a malformed entry '" + key
                            + "' (expected a bare property key), refusing to start");
                }
                refuseSecondClaim(key, NATIVE_INDEX + " " + key);
                nativeKeys.add(key);
            }
            return new Indexes(byKey, byVariable, nativeKeys);
        }

        private void record(String indexName, String entry, String[] parts, Channel channel) {
            int nameParts = channel == Channel.LEGACY ? 2 : 1;
            String indexedName = parts[nameParts - 1];
            String legacyAlias = channel == Channel.LEGACY ? parts[0] : "";
            String describedEntry = indexName + " " + entry;
            String earlier = classifiedBy.putIfAbsent(indexedName, describedEntry);
            if (earlier != null && !earlier.startsWith(indexName + " ")) {
                throw new IllegalStateException("The Harmony class indexes list " + indexedName + " under two classes ('"
                        + earlier + "' and '" + describedEntry + "'), refusing to start");
            }
            byVariable.putIfAbsent(indexedName, channel);
            if (parts.length == nameParts) {
                return;
            }
            String key = parts[nameParts];
            refuseSecondClaim(key, describedEntry);
            byKey.put(key, new Publication(HarmonyEnvironmentSecret.variableName(indexedName),
                    channel, legacyAlias, indexedName));
        }

        private void refuseSecondClaim(String key, String describedEntry) {
            String earlier = claimedBy.putIfAbsent(key, describedEntry);
            if (earlier != null) {
                throw new IllegalStateException("The Harmony class indexes claim the property key " + key + " twice ('"
                        + earlier + "' and '" + describedEntry + "'), refusing to start");
            }
        }

        /**
         * Splits an index entry into its colon-separated parts: the name parts the grammar requires
         * plus a trailing property key, optional only where the index admits a bare name for a
         * variable that fed no key. Every part is nonempty.
         */
        private static String[] parts(String indexName, String entry, int nameParts, boolean bareAdmitted) {
            String[] parts = entry.split(":", -1);
            boolean wellFormed = parts.length == nameParts + 1 || (bareAdmitted && parts.length == nameParts);
            for (String part : parts) {
                wellFormed &= !part.isEmpty();
            }
            if (!wellFormed) {
                String grammar = (nameParts == 2 ? "OLD:NEW" : "NAME") + (bareAdmitted ? "[:key]" : ":key");
                throw new IllegalStateException("Harmony class index " + indexName + " has a malformed entry '" + entry
                        + "' (expected " + grammar + "), refusing to start");
            }
            return parts;
        }
    }

    /**
     * The single highest environment feed governing the property key, or empty when the key is
     * purely store or factory owned. A key resolve recorded a feed for is served by that feed and
     * never read raw, whatever spelling the environment carries: an operator, legacy or derived
     * publication whose surface is present answers its channel with the value the bootstrap
     * published under the carrier or the companion's file, and a default publication answers
     * DEFAULT with the published carrier, below the store. A key resolve recorded nothing for, a natively
     * declared key included, answers the raw spelling the environment carries. A returned
     * {@link Feed#aboveStore()} is the lock signal.
     */
    public Optional<Feed> governingFeed(String key) {
        Publication publication = indexes.byKey().get(key);
        if (publication == null) {
            return rawFeed(key);
        }
        if (!environment.containsKey(publication.surface())) {
            // indexed under a class but absent from the environment: nothing feeds the key, and the
            // published carrier is the bootstrap's, never the raw channel
            return Optional.empty();
        }
        if (publication.channel() == Channel.DEFAULT) {
            String published = environment.get(HarmonyEnvironmentNames.publishedName(key));
            return published == null ? Optional.empty()
                    : Optional.of(new Feed(Channel.DEFAULT, publication.variable(), published));
        }
        String value = publishedValue(key, publication);
        if (value == null) {
            // the bootstrap published nothing under the carrier: a transform kind met an empty
            // value, so the property is not environment-controlled at this level
            return Optional.empty();
        }
        return Optional.of(new Feed(publication.channel(), publication.lockVariable(), value));
    }

    /** The governing operator, legacy, raw or derived feed above the configuration store. */
    public Optional<Feed> aboveStoreFeed(String key) {
        return governingFeed(key).filter(Feed::aboveStore);
    }

    /**
     * The value the bootstrap published under the key's carrier, or, for a key whose indexed
     * surface is a {@code _FILE} companion, the content of the file the companion names, read once
     * and carried in the feed only, never in the environment. This is the one site that applies
     * the native envelope: every non-empty value of an encrypted property is wrapped in the
     * cleartext envelope the application's property reader expects, bare carrier and companion
     * alike, so the ladder and the store see one representation whichever form delivered the
     * value, and an empty secret parses to null both ways. The raw channel is never wrapped: a raw
     * declaration carries the application's own grammar.
     */
    private String publishedValue(String key, Publication publication) {
        if (!publication.companionFed()) {
            return envelope(key, environment.get(HarmonyEnvironmentNames.publishedName(key)));
        }
        return openedCompanions.computeIfAbsent(key, ignored -> envelope(key, secrets.read(publication.variable())));
    }

    private static String envelope(String key, String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        boolean encrypted = SMPPropertyEnum.getByProperty(key).map(SMPPropertyEnum::isEncrypted).orElse(false);
        return encrypted ? SecurityUtils.DECRYPTED_TOKEN_PREFIX + value + "}" : value;
    }

    /**
     * The operator-provided HARMONY_* variables of the boot snapshot, sorted by name: the classes
     * operator and legacy (a legacy-fed variable appears under its canonical renamed name, the one
     * present in the environment after resolution). Derived and default classes are platform-set and
     * excluded. This enumeration feeds the boot operator config census line.
     */
    public SortedMap<String, String> operatorVariables() {
        SortedMap<String, String> variables = new TreeMap<>();
        for (Map.Entry<String, String> candidate : environment.entrySet()) {
            if (!candidate.getKey().startsWith("HARMONY_")) {
                continue;
            }
            Channel classification = indexes.byVariable().get(candidate.getKey());
            if (classification != null
                    && CATALOG_DECLARATION_CHANNELS.contains(classification)) {
                variables.put(candidate.getKey(), candidate.getValue());
            }
        }
        return variables;
    }

    /**
     * The classification of a HARMONY variable by the name the indexes list it under, the
     * variable itself or its {@code _FILE} companion, null for a name no index lists. This is the
     * plain lookup that serves the census and the material tool, which read ownership by HARMONY
     * name and never a feed.
     */
    public Channel classificationOf(String harmonyVariable) {
        Channel classification = indexes.byVariable().get(harmonyVariable);
        if (classification != null) {
            return classification;
        }
        return indexes.byVariable().get(HarmonyEnvironmentSecret.companionName(harmonyVariable));
    }

    private Optional<Feed> rawFeed(String key) {
        // recognise exactly the names the upstream reader resolves, through the shared contract
        for (String candidate : HarmonyEnvironmentNames.candidates(key)) {
            String value = environment.get(candidate);
            if (value != null) {
                return Optional.of(new Feed(Channel.RAW, candidate, value));
            }
        }
        return Optional.empty();
    }

    private static void requireResolveRan(Map<String, String> environment) {
        if (environment.get(RESOLVE_SENTINEL) == null) {
            throw new IllegalStateException("The resolved Harmony environment is missing: " + RESOLVE_SENTINEL
                    + " is not set. The supported start paths (the container entrypoint and the systemd service unit)"
                    + " run 'harmony-env resolve' and export the resolved environment before starting the JVM."
                    + " A JVM started outside them would silently drop the whole operator configuration,"
                    + " so it refuses to start instead");
        }
    }

    private static String[] tokens(String index) {
        if (index == null || index.isBlank()) {
            return new String[0];
        }
        return index.trim().split("\\s+");
    }

    private static Map<String, String> snapshot(Map<String, String> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
