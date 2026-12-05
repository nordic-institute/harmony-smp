package eu.europa.ec.edelivery.smp.utils;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentNames;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.config.init.HarmonySecurityMaterialProvisioner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_CLUSTER_ENABLED;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_INSTANCE_NAME;
import static eu.europa.ec.edelivery.smp.testutil.EnvironmentAssumptions.assumeUnset;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyConfigUpgradeToolTest {

    private static final String DATABASE_URL = "jdbc:h2:mem:upgrade-tool;DB_CLOSE_DELAY=-1";
    private static final String TUNED_VALUE = SMP_INSTANCE_NAME.getDefValue() + "-operator-tuned";
    private static final String RETIRED = "smp.http.forwarded.headers.enabled";
    private static final String VALID_DAYS = SMPPropertyEnum.PASSWORD_POLICY_VALID_DAYS.getProperty();
    private static final String EXPIRY_VARIABLE = "HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS";
    private static final String STOP = "The stored setting smp.passwordPolicy.validDays=0 meant immediate expiry and"
            + " means no expiry from 3.0.0. Declare HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS to decide the"
            + " expiry. Declaring 0 accepts no expiry.";

    /**
     * The five names Harmony SMP declares and DomiSMP 5.2 does not, which its first start never
     * writes.
     */
    private static final Set<String> NAMES_DOMISMP_DOES_NOT_DECLARE = Set.of(
            "identifiersBehaviour.ParticipantIdentifierScheme.ebCore.ConcatWithDoubleColon",
            "mail.smtp.connectiontimeout", "mail.smtp.starttls.enable", "mail.smtp.starttls.required",
            "mail.smtp.timeout");

    private Connection connection;

    @BeforeEach
    void before() throws SQLException {
        connection = DriverManager.getConnection(DATABASE_URL);
        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS SMP_CONFIGURATION");
            statement.execute("CREATE TABLE SMP_CONFIGURATION ("
                    + " PROPERTY_NAME VARCHAR(512) NOT NULL PRIMARY KEY,"
                    + " PROPERTY_VALUE VARCHAR(4000))");
        }
    }

    @AfterEach
    void after() throws SQLException {
        connection.close();
    }

    @Test
    void aRowAnOperatorDeclarationMasksIsNamedAndNeitherValueIsPrinted() throws SQLException {
        insert(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);
        insert(KEYSTORE_PASSWORD.getProperty(), "stored-ciphertext");

        Run run = execute(operatorFeeds(Map.of(SMP_INSTANCE_NAME.getProperty(), "EnvName",
                KEYSTORE_PASSWORD.getProperty(), "operator-plain")), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertTrue(run.output().contains(masked(KEYSTORE_PASSWORD.getProperty())), run.output());
        assertTrue(run.output().contains(masked(SMP_INSTANCE_NAME.getProperty())), run.output());
        for (String value : List.of(TUNED_VALUE, "EnvName", "stored-ciphertext", "operator-plain")) {
            assertFalse(run.output().contains(value), run.output());
        }
        assertStoredValue(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);
        assertStoredValue(KEYSTORE_PASSWORD.getProperty(), "stored-ciphertext");
    }

    @Test
    void aNullStoredRowIsMaskedByAnOperatorDeclarationToo() throws SQLException {
        String property = SMPPropertyEnum.CREDENTIALS_RESET_URL.getProperty();
        insert(property, null);

        Run run = execute(operatorFeeds(Map.of(property, "https://operator.example/reset")), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertTrue(run.output().contains(masked(property)), run.output());
        assertStoredValue(property, null);
    }

    @Test
    void aComputedOrDefaultFeedMasksNothing() throws SQLException {
        // a computed value belongs to the platform and a catalog default sits below the row, and
        // neither is a declaration the operator could withdraw
        insert(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);
        for (Channel channel : new Channel[]{Channel.DERIVED, Channel.DEFAULT}) {
            Run run = execute(feeds(channel, Map.of(SMP_INSTANCE_NAME.getProperty(), "EnvName")), true);

            assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
            assertFalse(run.output().contains("masked"), channel + " must mask nothing: " + run.output());
        }
    }

    @Test
    void aLegacyAliasOrANativeSpellingMasksARowLikeTheCatalogVariable() throws SQLException {
        String property = SMP_INSTANCE_NAME.getProperty();
        insert(property, TUNED_VALUE);

        Run legacy = execute(feeds(Channel.LEGACY, Map.of(property, "EnvName")), true);
        Run nativeSpelling = execute(rawDeclaration(property, "EnvName"), true);

        assertTrue(legacy.output().contains(masked(property, "OLD_" + variableOf(property))), legacy.output());
        assertTrue(nativeSpelling.output().contains(masked(property, property)), nativeSpelling.output());
        for (Run run : List.of(legacy, nativeSpelling)) {
            assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
            assertFalse(run.output().contains(TUNED_VALUE), run.output());
            assertFalse(run.output().contains("EnvName"), run.output());
        }
    }

    @Test
    void aRowNoFeedGovernsIsNeitherReportedNorRemoved() throws SQLException {
        insert(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);

        Run run = execute(noFeeds(), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertFalse(run.output().contains("masked"), run.output());
        assertStoredValue(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);
    }

    @Test
    void everyStoredRowSurvivesARunTheDefaultValuedOnesIncluded() throws SQLException {
        insert(SMP_INSTANCE_NAME.getProperty(), SMP_INSTANCE_NAME.getDefValue());
        insert(SMP_CLUSTER_ENABLED.getProperty(), SMP_CLUSTER_ENABLED.getDefValue());
        insert(SMPPropertyEnum.HTTP_PROXY_USER.getProperty(), "");
        insert(SMPPropertyEnum.HTTP_PROXY_PASSWORD.getProperty(), "");
        insert(SMPPropertyEnum.CREDENTIALS_RESET_URL.getProperty(), null);
        insert("extension.unknown.property", "kept");
        for (String property : HarmonySecurityMaterialProvisioner.PROVISIONED_ROW_PROPERTIES) {
            insert(property, SMPPropertyEnum.getByProperty(property).orElseThrow().getDefValue());
        }
        Map<String, String> before = storedRows();

        Run run = execute(noFeeds(), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertEquals(before, storedRows());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "00", "-0"})
    void aStoredZeroExpiryStopsTheRunUntilTheOperatorDeclaresTheExpiryZeroIncluded(String storedZero)
            throws SQLException {
        insert(VALID_DAYS, storedZero);
        insert(RETIRED, "true");
        Map<String, String> before = storedRows();

        // nothing declared, the catalog default every resolved environment publishes, a computed
        // value and a native spelling of the key: none is the declaration of the catalog variable
        Map<String, HarmonyProvenance> undecided = new LinkedHashMap<>();
        undecided.put("no feed", noFeeds());
        undecided.put("DEFAULT", feeds(Channel.DEFAULT, Map.of(VALID_DAYS, "0"), EXPIRY_VARIABLE));
        undecided.put("DERIVED", feeds(Channel.DERIVED, Map.of(VALID_DAYS, "30"), EXPIRY_VARIABLE));
        undecided.put("RAW", rawDeclaration(VALID_DAYS, "30"));
        for (Map.Entry<String, HarmonyProvenance> feed : undecided.entrySet()) {
            for (boolean dryRun : new boolean[]{true, false}) {
                Run stopped = execute(feed.getValue(), dryRun);

                assertEquals(HarmonyConfigUpgradeTool.EXIT_GATED, stopped.code(), feed.getKey());
                assertEquals(STOP + System.lineSeparator(), stopped.output(), feed.getKey());
                assertEquals(before, storedRows(), "a stopped run writes nothing: " + feed.getKey());
            }
        }

        List<HarmonyProvenance> declarations = List.of(
                feeds(Channel.OPERATOR, Map.of(VALID_DAYS, "0"), EXPIRY_VARIABLE),
                feeds(Channel.OPERATOR, Map.of(VALID_DAYS, "30"), EXPIRY_VARIABLE),
                feeds(Channel.LEGACY, Map.of(VALID_DAYS, "30"), EXPIRY_VARIABLE));
        for (HarmonyProvenance declaration : declarations) {
            Run cleared = execute(declaration, false);

            assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, cleared.code(), cleared.output());
            assertTrue(cleared.output().startsWith("Your stored smp.passwordPolicy.validDays=0 is superseded by"
                    + " HARMONY_AUTH_CONSOLE_PASSWORD_EXPIRATION_DAYS." + System.lineSeparator()), cleared.output());
            assertStoredValue(VALID_DAYS, storedZero);
        }
    }

    @Test
    void theRetiredForwardedHeaderRowLeavesWithItsNoticeOnlyOnceTheStopIsCleared() throws Exception {
        insert(VALID_DAYS, "0");
        insert(RETIRED, "true");

        Run stopped = execute(noFeeds(), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_GATED, stopped.code());
        assertStoredValue(RETIRED, "true");
        assertFalse(stopped.output().contains("was removed"));

        Run cleared = execute(feeds(Channel.OPERATOR, Map.of(VALID_DAYS, "30"), EXPIRY_VARIABLE), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, cleared.code());
        assertFalse(rowExists(RETIRED));
        assertTrue(cleared.output().contains("HARMONY_HTTP_FORWARDED_HEADERS_ENABLED=true"));
        assertTrue(cleared.output().contains("HARMONY_HTTP_FORWARDED_HEADERS_TRUSTED_PROXY_PATTERN"));
        assertTrue(cleared.output().contains(
                "smp.http.forwarded.headers.enabled is retired and its stored value (true) was removed."));
        assertTrue(cleared.output().contains("Without them the response URLs follow the connection as the SMP sees it."));
    }

    @Test
    void theEvaluationOnlyCallWritesNothingTheRetiredRowIncluded() throws SQLException {
        insert(RETIRED, "true");
        insert(SMP_CLUSTER_ENABLED.getProperty(), SMP_CLUSTER_ENABLED.getDefValue());
        insert(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);
        Map<String, String> before = storedRows();

        Run run = execute(operatorFeeds(Map.of(SMP_INSTANCE_NAME.getProperty(), "EnvName")), true);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertEquals(before, storedRows());
        assertTrue(run.output().contains(masked(SMP_INSTANCE_NAME.getProperty())), run.output());
        assertTrue(run.output().endsWith("Harmony configuration upgrade evaluated: nothing was written."
                + System.lineSeparator()), run.output());
        assertFalse(run.output().contains("was removed"));
    }

    @Test
    void aStoreSeededAsNativeDomiSmpSeedsItIsConservedAndReadWithoutHarmonyParticulars() throws SQLException {
        // DomiSMP 5.2 writes every property it declares on its first start, with its initial value,
        // the two generated store passwords encrypted as bare Base64 and, for backup, in clear
        // under their .decrypted names. Four of its names this version no longer declares: it
        // retires the forwarded-headers one and conserves the other three untouched
        Map<String, String> seeded = new TreeMap<>();
        for (SMPPropertyEnum property : SMPPropertyEnum.values()) {
            if (!NAMES_DOMISMP_DOES_NOT_DECLARE.contains(property.getProperty())) {
                seeded.put(property.getProperty(), property.getDefValue() == null ? "" : property.getDefValue().trim());
            }
        }
        seeded.put(KEYSTORE_PASSWORD.getProperty(), "bmF0aXZlLWtleXN0b3JlLWNpcGhlcnRleHQ=");
        seeded.put(SMPPropertyEnum.TRUSTSTORE_PASSWORD.getProperty(), "bmF0aXZlLXRydXN0c3RvcmUtY2lwaGVydGV4dA==");
        seeded.put("smp.keystore.password.decrypted", "native-keystore-clear");
        seeded.put("smp.truststore.password.decrypted", "native-truststore-clear");
        seeded.put(RETIRED, "false");
        seeded.put("smp.alert.credentials.serverInstance", "localhost");
        for (Map.Entry<String, String> row : seeded.entrySet()) {
            insert(row.getKey(), row.getValue());
        }

        Run run = execute(operatorFeeds(Map.of(SMP_INSTANCE_NAME.getProperty(), "EnvName")), false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code(), run.output());
        seeded.remove(RETIRED);
        assertEquals(seeded, storedRows());
        assertEquals(1, run.output().lines().filter(line -> line.startsWith("masked [")).count(), run.output());
        assertTrue(run.output().contains(masked(SMP_INSTANCE_NAME.getProperty())), run.output());
        assertTrue(run.output().contains("its stored value (false) was removed."), run.output());
        for (String secret : List.of("native-keystore-clear", "native-truststore-clear",
                "bmF0aXZlLWtleXN0b3JlLWNpcGhlcnRleHQ=", "bmF0aXZlLXRydXN0c3RvcmUtY2lwaGVydGV4dA==")) {
            assertFalse(run.output().contains(secret), run.output());
        }
    }

    @Test
    void aPasswordGivenAsAnArgumentIsRefusedBeforeAnythingIsReadAndNeverEchoed() throws SQLException {
        insert(RETIRED, "true");
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        toolLogger().addAppender(log);
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        int code;
        try (PrintStream capture = new PrintStream(printed, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            System.setErr(capture);
            code = HarmonyConfigUpgradeTool.run("--db-url", DATABASE_URL, "--db-user", "", "--db-password", "s3cret");
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            toolLogger().detachAppender(log);
        }

        assertEquals(HarmonyConfigUpgradeTool.EXIT_ERROR, code);
        List<String> logged = log.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertEquals(List.of("Unknown option [--db-password]. Usage: HarmonyConfigUpgradeTool --db-url <url>"
                + " --db-user <user> [--dry-run]"), logged);
        assertFalse(printed.toString(StandardCharsets.UTF_8).contains("s3cret"));
        assertStoredValue(RETIRED, "true");
    }

    @Test
    void theInvocationTheMigrationMakesRunsTheEvaluationOnlyAnEmptyUserIncluded() throws SQLException {
        assumeUnset("HARMONY_DB_PASSWORD", "HARMONY_DB_PASSWORD_FILE", HarmonyProvenance.OPERATOR_INDEX,
                HarmonyProvenance.LEGACY_INDEX, HarmonyProvenance.DERIVED_INDEX, HarmonyProvenance.DEFAULT_INDEX,
                HarmonyProvenance.NATIVE_INDEX);
        insert(RETIRED, "true");
        PrintStream original = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        int code;
        try (PrintStream capture = new PrintStream(printed, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            code = HarmonyConfigUpgradeTool.run("--db-url", DATABASE_URL, "--db-user", "", "--dry-run");
        } finally {
            System.setOut(original);
        }

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, code);
        assertEquals("Harmony configuration upgrade evaluated: nothing was written." + System.lineSeparator(),
                printed.toString(StandardCharsets.UTF_8));
        assertStoredValue(RETIRED, "true");
    }

    @Test
    void aResolvedOperatorIndexNamesTheStoredRowItMasks() throws Exception {
        insert(SMP_INSTANCE_NAME.getProperty(), TUNED_VALUE);

        HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(
                Map.of(HarmonyProvenance.RESOLVE_SENTINEL, "1",
                        HarmonyProvenance.OPERATOR_INDEX, "HARMONY_INSTANCE_NAME:" + SMP_INSTANCE_NAME.getProperty(),
                        "HARMONY_INSTANCE_NAME", "EnvTunedName", "SMP_INSTANCE_NAME", "EnvTunedName"));
        Run run = execute(provenance, false);

        assertEquals(HarmonyConfigUpgradeTool.EXIT_OK, run.code());
        assertTrue(run.output().contains("masked [" + SMP_INSTANCE_NAME.getProperty() + "]: HARMONY_INSTANCE_NAME"
                + " governs this setting."), "a live operator feed must be found and named: " + run.output());
    }

    private record Run(int code, String output) {
    }

    private Run execute(HarmonyProvenance provenance, boolean dryRun) throws SQLException {
        PrintStream original = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            int code = HarmonyConfigUpgradeTool.execute(connection, provenance, dryRun);
            return new Run(code, output.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(original);
        }
    }

    private static String masked(String property) {
        return masked(property, variableOf(property));
    }

    private static String masked(String property, String variable) {
        return "masked [" + property + "]: " + variable + " governs this setting. The stored row"
                + " applies only if that declaration is withdrawn.";
    }

    /** The key declared natively in its own dotted spelling, which no class index records. */
    private static HarmonyProvenance rawDeclaration(String key, String value) {
        return new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of(key, value));
    }

    private static String variableOf(String property) {
        return "HARMONY_" + property.replace('.', '_').toUpperCase(Locale.ROOT);
    }

    private static Logger toolLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyConfigUpgradeTool.class);
    }

    private static HarmonyProvenance noFeeds() {
        return new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of());
    }

    private static HarmonyProvenance operatorFeeds(Map<String, String> valueByUpstreamKey) {
        return feeds(Channel.OPERATOR, valueByUpstreamKey);
    }

    private static HarmonyProvenance feeds(Channel channel, Map<String, String> valueByUpstreamKey) {
        return feeds(channel, valueByUpstreamKey, null);
    }

    /**
     * One channel's feeds, each variable (the given one, or the key's HARMONY form) indexed with
     * the key it fed.
     */
    private static HarmonyProvenance feeds(Channel channel, Map<String, String> valueByUpstreamKey, String variableName) {
        StringBuilder entries = new StringBuilder();
        Map<String, String> environment = new LinkedHashMap<>();
        for (Map.Entry<String, String> feed : valueByUpstreamKey.entrySet()) {
            String variable = variableName != null ? variableName : variableOf(feed.getKey());
            String entry = variable + ":" + feed.getKey();
            entries.append(channel == Channel.LEGACY ? "OLD_" + variable + ":" + entry : entry).append(' ');
            environment.put(variable, feed.getValue());
            environment.put(HarmonyEnvironmentNames.publishedName(feed.getKey()), feed.getValue());
        }
        String index = switch (channel) {
            case OPERATOR -> HarmonyProvenance.OPERATOR_INDEX;
            case LEGACY -> HarmonyProvenance.LEGACY_INDEX;
            case DERIVED -> HarmonyProvenance.DERIVED_INDEX;
            case DEFAULT -> HarmonyProvenance.DEFAULT_INDEX;
            case RAW -> throw new IllegalArgumentException("a raw feed has no index entry");
        };
        return new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of(index, entries.toString())), environment);
    }

    private void insert(String property, String value) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO SMP_CONFIGURATION (PROPERTY_NAME, PROPERTY_VALUE) VALUES (?, ?)")) {
            statement.setString(1, property);
            statement.setString(2, value);
            statement.executeUpdate();
        }
    }

    private Map<String, String> storedRows() throws SQLException {
        Map<String, String> rows = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT PROPERTY_NAME, PROPERTY_VALUE FROM SMP_CONFIGURATION")) {
            while (resultSet.next()) {
                rows.put(resultSet.getString(1), resultSet.getString(2));
            }
        }
        return rows;
    }

    private void assertStoredValue(String property, String expected) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT PROPERTY_VALUE FROM SMP_CONFIGURATION WHERE PROPERTY_NAME = ?")) {
            statement.setString(1, property);
            try (ResultSet resultSet = statement.executeQuery()) {
                assertTrue(resultSet.next(), "the row must survive: " + property);
                assertEquals(expected, resultSet.getString(1));
            }
        }
    }

    private boolean rowExists(String property) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM SMP_CONFIGURATION WHERE PROPERTY_NAME = ?")) {
            statement.setString(1, property);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }
}
