package eu.europa.ec.edelivery.smp.config;

import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;

/**
 * The single home of the SMP source precedence. It answers two questions with one ladder: the
 * effective raw value of one property (what the boot-time initializers need before the cache exists)
 * and the whole effective configuration of one cache rebuild, as an immutable snapshot.
 *
 * <p>The ladder per property, highest first:
 * <ol>
 *   <li>the operator, legacy, raw or derived environment feed, above the store.</li>
 *   <li>the UI store row.</li>
 *   <li>the catalog default, below the store.</li>
 *   <li>the factory default.</li>
 * </ol>
 * The provenance returns the single highest environment feed, which is sufficient because each source
 * masks the ones below it.
 *
 * <p>Pure: the parse primitive (encryption, type coercion) is injected as a {@link ValueParser}, so
 * the crypto and the security folder stay in {@code ConfigurationDao}. An invalid candidate (the
 * parser throws) logs an ERROR and falls to the next source, so one typo in a tuning value can never
 * abort the whole refresh. The exception is a {@link HarmonyFatalValueException} (a decryption or
 * encryption-key failure): it is rethrown to abort the rebuild, because falling through would
 * silently replace a secret with a default.
 *
 * <p>{@code ENCRYPTION_FILENAME} is resolved first so the encryption key file is known before the
 * encrypted properties are parsed.
 */
public final class HarmonyConfigurationResolver {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyConfigurationResolver.class);

    private HarmonyConfigurationResolver() {
    }

    /** Parses one resolved raw value into its effective object, applying the upstream encryption and type rules. */
    @FunctionalInterface
    public interface ValueParser {
        /**
         * @param encryptionKeyFile the resolved encryption key file (for encrypted properties), may be null
         * @return the parsed value (may be null)
         * @throws RuntimeException if the raw value is invalid for the property (drives fall-through)
         */
        Object parse(SMPPropertyEnum property, String rawValue, File encryptionKeyFile);
    }

    /**
     * Immutable result of one rebuild: the effective raw bag and the parsed values, swapped atomically
     * by the caller.
     */
    public record ResolvedConfiguration(Properties effectiveRaw, Map<String, Object> parsedValues) {
    }

    /**
     * The effective raw value of one property, without parsing anything. The boot initializers resolve
     * store coordinates and passwords through this before the property cache exists.
     *
     * @param databaseRows   the UI store rows, property key to stored value
     * @param provenance     the boot provenance snapshot
     * @param factoryFallback the value to use when no source above the factory floor is present
     * @return the highest present value, or {@code factoryFallback} when none is
     */
    public static String effectiveRawValue(SMPPropertyEnum property, Properties databaseRows,
                                           HarmonyProvenance provenance, String factoryFallback) {
        List<Candidate> candidates = ladder(property, databaseRows, provenance, factoryFallback);
        return candidates.isEmpty() ? null : candidates.get(0).value();
    }

    /**
     * Resolves every {@link SMPPropertyEnum} through the ladder.
     *
     * @param databaseRows   the UI store rows, property key to stored value
     * @param provenance     the boot provenance snapshot (the above-store and below-store feeds)
     * @param securityFolder the security folder, only used to build the encryption key file
     * @param parser         the upstream parse primitive
     */
    public static ResolvedConfiguration resolve(Properties databaseRows, HarmonyProvenance provenance,
                                                File securityFolder, ValueParser parser) {
        Properties effectiveRaw = new Properties();
        Map<String, Object> parsedValues = new HashMap<>();

        // ENCRYPTION_FILENAME first: its parsed value is the encryption key file the rest depend on
        Resolution encryption = resolveOne(ENCRYPTION_FILENAME, databaseRows, provenance, parser, null);
        record(effectiveRaw, parsedValues, ENCRYPTION_FILENAME, encryption);
        File encryptionKeyFile = encryption.parsed() instanceof File resolvedFile ? resolvedFile : null;
        if (encryptionKeyFile == null && securityFolder != null && encryption.raw() != null) {
            // the parser declined to build the file (for example it threw): fall back to the conventional path
            encryptionKeyFile = new File(securityFolder, encryption.raw());
        }

        for (SMPPropertyEnum property : SMPPropertyEnum.values()) {
            if (property == ENCRYPTION_FILENAME) {
                continue;
            }
            Resolution resolution = resolveOne(property, databaseRows, provenance, parser, encryptionKeyFile);
            record(effectiveRaw, parsedValues, property, resolution);
        }
        return new ResolvedConfiguration(effectiveRaw, parsedValues);
    }

    private static Resolution resolveOne(SMPPropertyEnum property, Properties databaseRows,
                                         HarmonyProvenance provenance, ValueParser parser, File encryptionKeyFile) {
        List<Candidate> candidates = ladder(property, databaseRows, provenance, property.getDefValue());
        for (Candidate candidate : candidates) {
            try {
                Object parsed = parser.parse(property, candidate.value(), encryptionKeyFile);
                return new Resolution(candidate.value(), parsed);
            } catch (HarmonyFatalValueException fatal) {
                // do not fall through: a lower source would silently substitute a default for a secret
                // and disable the feature depending on it. Abort loudly. The fall-through below is
                // for recoverable validation errors only.
                throw fatal;
            } catch (RuntimeException invalidValue) {
                LOG.error("Harmony resolution: property [{}] value from [{}] is invalid, leaving the property to the next source. Error: [{}]",
                        property.getProperty(), candidate.source(), ExceptionUtils.getRootCauseMessage(invalidValue));
            }
        }
        if (!candidates.isEmpty()) {
            // every candidate failed to parse, including the factory default: a catalog or programming
            // error (a valid factory default must always parse). An empty ladder (null factory default
            // and nothing set) is a legitimately unset property, so it stays silent.
            LOG.error("Harmony resolution: property [{}] has no usable value, every source failed to parse including the factory default [{}]. The property is left unparsed",
                    property.getProperty(), property.getDefValue());
        }
        // keep the key present at its (unparsed) factory default so getCachedProperty still has a string
        return new Resolution(property.getDefValue(), null);
    }

    /**
     * The ladder candidates for a property, highest first, skipping absent sources. The provenance
     * feed is either above the store or below it (never both), so at most one provenance candidate
     * appears, at the right place.
     */
    private static List<Candidate> ladder(SMPPropertyEnum property, Properties databaseRows,
                                          HarmonyProvenance provenance, String factoryFallback) {
        List<Candidate> candidates = new ArrayList<>();
        Optional<Feed> feed = provenance.governingFeed(property.getProperty());

        feed.filter(Feed::aboveStore)
                .ifPresent(above -> candidates.add(new Candidate(above.value(), above.channel().name())));

        String stored = databaseRows.getProperty(property.getProperty());
        if (stored != null) {
            candidates.add(new Candidate(stored, "STORE"));
        }

        feed.filter(Feed::belowStore)
                .ifPresent(below -> candidates.add(new Candidate(below.value(), "CATALOG_DEFAULT")));

        if (factoryFallback != null) {
            candidates.add(new Candidate(factoryFallback, "FACTORY_DEFAULT"));
        }
        return candidates;
    }

    private static void record(Properties effectiveRaw, Map<String, Object> parsedValues,
                               SMPPropertyEnum property, Resolution resolution) {
        if (resolution.raw() != null) {
            effectiveRaw.setProperty(property.getProperty(), resolution.raw());
        }
        parsedValues.put(property.getProperty(), resolution.parsed());
    }

    /** One candidate source's raw value with the name the diagnostics use for it. */
    private record Candidate(String value, String source) {
    }

    /** One property's outcome: the raw value that won and its parsed form (null when none parsed). */
    private record Resolution(String raw, Object parsed) {
    }
}
