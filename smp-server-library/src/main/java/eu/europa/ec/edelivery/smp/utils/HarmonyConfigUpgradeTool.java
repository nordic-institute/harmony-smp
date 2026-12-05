package eu.europa.ec.edelivery.smp.utils;

import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Feed;
import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import static eu.europa.ec.edelivery.smp.utils.HarmonyOfflineConfigStore.DATABASE_URL_OPTION;
import static eu.europa.ec.edelivery.smp.utils.HarmonyOfflineConfigStore.DATABASE_USER_OPTION;

/**
 * Reads the stored configuration of a database an earlier version populated, a Harmony 2.x SMP or a
 * native DomiSMP, before this version starts on it, using the resolved startup environment and the
 * {@code java -cp WEB-INF/lib/*} invocation pattern. Every stored row is conserved, because an earlier
 * version seeded rows of its own and nothing tells a seeded value from an operator's choice. The
 * run:
 * <ol>
 *   <li>stops on a stored {@code smp.passwordPolicy.validDays=0} until the operator declares the
 *       expiry through {@code HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS}, because the same zero
 *       meant immediate expiry and now means no expiry</li>
 *   <li>names every stored row an operator-controlled environment feed masks, never its value</li>
 *   <li>removes the row of the retired forwarded-headers property, with its notice</li>
 * </ol>
 *
 * <p>Invocation contract: it must run with the resolved environment the service itself starts with.
 * The provenance assembly enforces that through the resolve sentinel, and the enforcement is
 * load-bearing rather than defensive: the operator's variables may carry names of the previous
 * major version, which only the resolve step renames, so an unresolved run would report no masked
 * row and accept no declaration.
 *
 * <p>{@code --dry-run} reads, evaluates the stop and prints the report, and writes nothing.
 *
 * <p>Output discipline: standard output carries the report, which is the product of the run, and
 * the logger carries diagnostics. The database password arrives only through the environment or its
 * file companion.
 */
public final class HarmonyConfigUpgradeTool {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyConfigUpgradeTool.class);

    static final int EXIT_OK = 0;
    static final int EXIT_ERROR = 1;
    static final int EXIT_GATED = 2;

    private static final String DRY_RUN_OPTION = "--dry-run";
    private static final String USAGE = "Usage: HarmonyConfigUpgradeTool " + DATABASE_URL_OPTION + " <url> "
            + DATABASE_USER_OPTION + " <user> [" + DRY_RUN_OPTION + "]";
    private static final String RETIRED_FORWARDED_HEADERS_PROPERTY = "smp.http.forwarded.headers.enabled";

    private HarmonyConfigUpgradeTool() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    static int run(String... args) {
        HarmonyCommandLine commandLine;
        try {
            commandLine = HarmonyCommandLine.parse(args,
                    Set.of(DATABASE_URL_OPTION, DATABASE_USER_OPTION), Set.of(DRY_RUN_OPTION));
        } catch (IllegalArgumentException badCommandLine) {
            LOG.error("{}. {}", badCommandLine.getMessage(), USAGE);
            return EXIT_ERROR;
        }
        String url = commandLine.value(DATABASE_URL_OPTION);
        String user = commandLine.value(DATABASE_USER_OPTION);
        if (url == null || user == null) {
            LOG.error("Both {} and {} are required. {}", DATABASE_URL_OPTION, DATABASE_USER_OPTION, USAGE);
            return EXIT_ERROR;
        }

        try {
            HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(System.getenv());
            String password = HarmonyOfflineConfigStore.readPassword();
            try (Connection connection = HarmonyOfflineConfigStore.open(commandLine, password)) {
                return execute(connection, provenance, commandLine.has(DRY_RUN_OPTION));
            }
        } catch (IllegalStateException environmentRefusal) {
            LOG.error("Harmony configuration upgrade check refused: [{}]", environmentRefusal.getMessage());
            return EXIT_ERROR;
        } catch (SQLException databaseFailure) {
            LOG.error("Harmony configuration upgrade check could not query the database: [{}]",
                    databaseFailure.getMessage());
            return EXIT_ERROR;
        }
    }

    /**
     * Reads the store, stops on a stored zero expiry the operator has not decided, names the masked
     * rows and, outside a dry run, removes the retired row.
     *
     * @return {@link #EXIT_GATED} when the stop holds, otherwise {@link #EXIT_OK}
     */
    static int execute(Connection connection, HarmonyProvenance provenance, boolean dryRun) throws SQLException {
        SortedMap<String, String> storedValues = readStoredConfiguration(connection);

        String validDays = SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS.getProperty();
        if (isStoredZeroExpiry(storedValues.get(validDays))) {
            // a native spelling of the key feeds it as RAW, which is not the declaration of the
            // catalog variable the stop asks for
            boolean declared = provenance.governingFeed(validDays).map(Feed::channel)
                    .filter(HarmonyProvenance.CATALOG_DECLARATION_CHANNELS::contains).isPresent();
            if (!declared) {
                System.out.println("The stored setting " + validDays + "=0 meant immediate expiry and"
                        + " means no expiry from 3.0.0. Declare HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS to"
                        + " decide the expiry. Declaring 0 accepts no expiry.");
                return EXIT_GATED;
            }
            System.out.println("Your stored " + validDays + "=0 is superseded by"
                    + " HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS.");
        }

        for (String property : storedValues.keySet()) {
            if (RETIRED_FORWARDED_HEADERS_PROPERTY.equals(property)) {
                continue;
            }
            operatorFeed(provenance, property).ifPresent(feed -> System.out.println("masked [" + property + "]: "
                    + feed.variableName() + " governs this setting. The stored row applies only if that"
                    + " declaration is withdrawn."));
        }

        if (dryRun) {
            System.out.println("Harmony configuration upgrade evaluated: nothing was written.");
            return EXIT_OK;
        }
        if (storedValues.containsKey(RETIRED_FORWARDED_HEADERS_PROPERTY)) {
            removeRetiredRow(connection);
            System.out.println("The SMP now honours X-Forwarded-* headers only when"
                    + " HARMONY_HTTP_FORWARDED_HEADERS_ENABLED=true and only from the proxies named in"
                    + " HARMONY_HTTP_FORWARDED_HEADERS_TRUSTED_PROXY_PATTERN, set in the environment before"
                    + " the first start. The console property smp.http.forwarded.headers.enabled is retired"
                    + " and its stored value (" + storedValues.get(RETIRED_FORWARDED_HEADERS_PROPERTY)
                    + ") was removed. Behind a reverse proxy set both variables now. Without them the"
                    + " response URLs follow the connection as the SMP sees it.");
        }
        System.out.println("Harmony configuration upgrade complete.");
        return EXIT_OK;
    }

    private static Optional<Feed> operatorFeed(HarmonyProvenance provenance, String property) {
        return provenance.governingFeed(property)
                .filter(feed -> HarmonyProvenance.OPERATOR_CONTROLLED_CHANNELS.contains(feed.channel()));
    }

    private static boolean isStoredZeroExpiry(String value) {
        try {
            return Integer.valueOf(0).equals(PropertyUtils.parseProperty(
                    SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS, value, null));
        } catch (SMPRuntimeException invalidDays) {
            return false;
        }
    }

    private static SortedMap<String, String> readStoredConfiguration(Connection connection) throws SQLException {
        return new TreeMap<>(HarmonyOfflineConfigStore.readRows(connection));
    }

    private static void removeRetiredRow(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM SMP_CONFIGURATION WHERE PROPERTY_NAME = ?")) {
            statement.setString(1, RETIRED_FORWARDED_HEADERS_PROPERTY);
            statement.executeUpdate();
        }
    }
}
