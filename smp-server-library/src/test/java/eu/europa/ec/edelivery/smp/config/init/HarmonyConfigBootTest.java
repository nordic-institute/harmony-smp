package eu.europa.ec.edelivery.smp.config.init;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.security.utils.SecurityUtils;
import eu.europa.ec.edelivery.smp.cluster.HarmonyLockRegistry;
import eu.europa.ec.edelivery.smp.config.SMPEnvironmentProperties;
import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentNames;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Channel;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance.Indexes;
import eu.europa.ec.edelivery.smp.data.dao.QueryNames;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import eu.europa.ec.edelivery.smp.data.model.user.DBUser;
import eu.europa.ec.edelivery.smp.exceptions.HarmonyImmutableDeliveryException.DeliveryShape;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.ENCRYPTION_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyBootProvenanceFixture.captureBootProvenance;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyLogAssertions.assertLogged;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HarmonyConfigBootTest {

    private static final String CONSOLE_PROPERTY = SMPPropertyEnum.SMP_INSTANCE_NAME.getProperty();
    private static final String FEED_VARIABLE = "HARMONY_FEED";
    private static final String KEY_FILE_NAME = "encryptionKey.key";
    private static final String KEYSTORE_FILE_NAME = "smp-keystore.p12";
    private static final String TRUSTSTORE_FILE_NAME = "smp-truststore.p12";
    private static final String KEYSTORE_PASSWORD_VALUE = "staged-keystore-password";
    private static final String TRUSTSTORE_PASSWORD_VALUE = "staged-truststore-password";

    @TempDir
    Path securityFolder;

    private final EntityManager entityManager = mock(EntityManager.class);
    private final EntityManagerFactory entityManagerFactory = mock(EntityManagerFactory.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final SMPEnvironmentProperties environmentProperties = mock(SMPEnvironmentProperties.class);
    private final HarmonyConfigBoot boot =
            new HarmonyConfigBoot(transactionManager, entityManagerFactory);

    private final Map<String, String> storedRows = new LinkedHashMap<>();
    /**
     * What the pass did, in order: the rebuild, the read of the stored names for the report, the
     * administrator step.
     */
    private final List<String> passRecord = new ArrayList<>();
    private ListAppender<ILoggingEvent> emittedLog;
    private HarmonyProvenance publishedBeforeTest;

    @BeforeEach
    void stageAProvisionedInstall() throws Exception {
        publishedBeforeTest = captureBootProvenance();
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        // the manager every unit of the pass receives from its own transaction
        TransactionSynchronizationManager.bindResource(entityManagerFactory, new EntityManagerHolder(entityManager));

        // a healthy install: the security rows and both store files are present and they agree, so the
        // provisioning step of the pass keeps them and touches nothing. The material is real because
        // that step proves on every boot that each store opens under the password its row holds.
        Path encryptionKey = securityFolder.resolve(KEY_FILE_NAME);
        SecurityUtils.generatePrivateSymmetricKey(encryptionKey.toFile(), true);
        SecurityUtils.Secret secret = SecurityUtils.readSecret(encryptionKey.toFile());
        stageStoreFile(KEYSTORE_FILE_NAME, KEYSTORE_PASSWORD_VALUE);
        stageStoreFile(TRUSTSTORE_FILE_NAME, TRUSTSTORE_PASSWORD_VALUE);
        storedRows.put(ENCRYPTION_FILENAME.getProperty(), KEY_FILE_NAME);
        storedRows.put(KEYSTORE_PASSWORD.getProperty(),
                SecurityUtils.encryptStringToBase64(secret, KEYSTORE_PASSWORD_VALUE));
        storedRows.put(TRUSTSTORE_PASSWORD.getProperty(),
                SecurityUtils.encryptStringToBase64(secret, TRUSTSTORE_PASSWORD_VALUE));
        storedRows.put(KEYSTORE_FILENAME.getProperty(), KEYSTORE_FILE_NAME);
        storedRows.put(TRUSTSTORE_FILENAME.getProperty(), TRUSTSTORE_FILE_NAME);

        stageAnInstallationThatAlreadyHasItsAdministrator();

        emittedLog = new ListAppender<>();
        emittedLog.start();
        componentLogger().addAppender(emittedLog);
    }

    /** An empty store of the platform's own format, keyed under the password its row will hold. */
    private void stageStoreFile(String fileName, String password) throws Exception {
        KeyStore store = KeyStore.getInstance(KEYSTORE_TYPE.getDefValue());
        store.load(null, null);
        try (OutputStream storeStream = Files.newOutputStream(securityFolder.resolve(fileName))) {
            store.store(storeStream, password.toCharArray());
        }
    }

    @AfterEach
    void restoreTheBootSlot() {
        TransactionSynchronizationManager.unbindResource(entityManagerFactory);
        componentLogger().detachAppender(emittedLog);
        HarmonyProvenance.publishBootProvenance(publishedBeforeTest);
    }

    @Test
    void thePassBuildsTheFirstSnapshotBeforeReportingTheMaskedRowsAndEnsuringTheAdministrator() {
        // the report reads the store after the rebuild, so a row the provisioning wrote in this same
        // pass is reported on this boot, and the administrator step closes the pass
        stageStore(CONSOLE_PROPERTY);
        publish(feedOn(Channel.OPERATOR, CONSOLE_PROPERTY, "EnvName"));

        boot.run(environmentProperties, securityFolder.toFile(),
                () -> passRecord.add("rebuild"));

        assertEquals(List.of("rebuild", "report", "admin"), passRecord);
    }

    @Test
    void aFailedPassReachesTheInitializationAsItselfAndNothingAfterTheFailureRuns() {
        // the DAO's initialization is the one caller: a failure of either unchecked kind propagates
        // as itself, so the node refuses to serve instead of answering with factory defaults
        stageStore();
        publish(noFeeds());
        IllegalStateException rebuildFailure = new IllegalStateException("the store is unreadable");
        NoClassDefFoundError brokenRuntime = new NoClassDefFoundError("a class the rebuild needs");

        IllegalStateException seen = assertThrows(IllegalStateException.class,
                () -> boot.run(environmentProperties, securityFolder.toFile(), () -> {
                    throw rebuildFailure;
                }));
        NoClassDefFoundError seenError = assertThrows(NoClassDefFoundError.class,
                () -> boot.run(environmentProperties, securityFolder.toFile(), () -> {
                    throw brokenRuntime;
                }));

        assertSame(rebuildFailure, seen);
        assertSame(brokenRuntime, seenError);
        assertTrue(passRecord.isEmpty(), "nothing after the failed rebuild runs");
    }

    /** The notice an operator reads at startup, once per store the console cannot replace. */
    @Test
    void theConsoleRefusalNoticeNamesTheStoreThePathAndTheDeliveryShape() {
        Path store = securityFolder.resolve(KEYSTORE_FILE_NAME);

        assertEquals("Console changes to the keystore at [" + store + "] will be refused: the destination is a"
                        + " single-file mount that cannot take a complete replacement.",
                HarmonyConfigBoot.consoleRefusalNotice("keystore", store, DeliveryShape.SINGLE_FILE_MOUNT));
        assertEquals("Console changes to the truststore at [" + store + "] will be refused: the destination is a"
                        + " read-only delivery that cannot take a complete replacement.",
                HarmonyConfigBoot.consoleRefusalNotice("truststore", store, DeliveryShape.READ_ONLY_DELIVERY));
    }

    /** The stores of this fixture are ordinary files on a writable volume, so the pass notices nothing. */
    @Test
    void anOrdinaryStoreDeliveryRaisesNoConsoleRefusalNotice() {
        stageStore();
        publish(noFeeds());

        boot.run(environmentProperties, securityFolder.toFile(), () -> { });

        assertTrue(emittedLog.list.stream().noneMatch(event -> event.getLevel() == Level.WARN
                && event.getFormattedMessage().startsWith("Console changes to the")), "no notice on an ordinary volume");
    }

    @Test
    void aJvmWithoutAPublishedProvenanceRefusesNamingTheInitializer() {
        // the initializer is the one publisher: a JVM it did not run in would otherwise serve the
        // whole operator configuration as if nobody had set it
        stageStore();
        publish(null);

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> boot.run(environmentProperties, securityFolder.toFile(),
                        () -> passRecord.add("rebuild")));

        assertTrue(refusal.getMessage().contains(HarmonyProvenance.BOOT_INDEX_INITIALIZER), refusal.getMessage());
        assertTrue(passRecord.isEmpty(), "nothing of the pass may run without a provenance");
    }

    @ParameterizedTest
    @EnumSource(value = Channel.class, names = {"OPERATOR", "LEGACY", "RAW", "DERIVED"})
    void aRowMaskedByAFeedAboveTheStoreIsKeptAndReportedByName(Channel channel) {
        // a declaration above the store is local policy while it is present: the row stays as the
        // operator's choice, and withdrawing the declaration reveals it again at the next start
        stageStore(CONSOLE_PROPERTY);
        publish(feedOn(channel, CONSOLE_PROPERTY, "EnvValue"));

        boot.run(environmentProperties, securityFolder.toFile(), () -> { });

        verify(entityManager, never()).remove(any());
        assertLogged(emittedLog, Level.INFO, HarmonyConfigBoot.MASKED_PREFIX + " [1]: [" + CONSOLE_PROPERTY + "]. ");
    }

    @Test
    void aRowUnderAPublishedDefaultIsKeptAndNotReported() {
        // a catalog default sits below the store and masks nothing at all
        stageStore(CONSOLE_PROPERTY);
        publish(feedOn(Channel.DEFAULT, CONSOLE_PROPERTY, "DefaultValue"));

        boot.run(environmentProperties, securityFolder.toFile(), () -> { });

        verify(entityManager, never()).remove(any());
        assertNothingReported();
    }

    @Test
    void aRowWithNoEnvironmentFeedIsKeptAndNotReported() {
        stageStore(CONSOLE_PROPERTY);
        publish(noFeeds());

        boot.run(environmentProperties, securityFolder.toFile(), () -> { });

        verify(entityManager, never()).remove(any());
        assertNothingReported();
    }

    @Test
    void theSecurityCustodyRowsFedFromTheEnvironmentAreKeptAndReportedAndTheBootStaysHealthy() {
        // an operator who feeds all three custody values through the environment still gets a healthy
        // boot: the rows are written by the provisioning rather than by the console, they are reported
        // like any masked row, and nothing is retired, so removing the variables again has a way back
        Map<String, String> environmentFeeds = new LinkedHashMap<>();
        environmentFeeds.put(ENCRYPTION_FILENAME.getProperty(), KEY_FILE_NAME);
        // the passwords the staged stores really carry: an operator feeding a value that opens nothing
        // is a different case, and it refuses at the provisioning instead of reaching the report
        // the bootstrap publishes the cleartext under the carrier: the provenance wraps it once
        environmentFeeds.put(KEYSTORE_PASSWORD.getProperty(), KEYSTORE_PASSWORD_VALUE);
        environmentFeeds.put(TRUSTSTORE_PASSWORD.getProperty(), TRUSTSTORE_PASSWORD_VALUE);
        environmentFeeds.put(CONSOLE_PROPERTY, "EnvName");
        stageStore(environmentFeeds.keySet().toArray(new String[0]));
        publish(operatorFeedOnEach(environmentFeeds));
        AtomicInteger rebuilds = new AtomicInteger();

        boot.run(environmentProperties, securityFolder.toFile(),
                rebuilds::incrementAndGet);

        assertEquals(1, rebuilds.get(), "the boot must stay healthy under an environment-fed custody");
        verify(entityManager, never()).remove(any());
        assertLogged(emittedLog, Level.INFO, HarmonyConfigBoot.MASKED_PREFIX + " [4]: [");
    }

    @Test
    void theProvenanceOfThePassIsTheOneTheInitializerPublished() {
        stageStore();
        HarmonyProvenance published = noFeeds();
        publish(published);

        boot.run(environmentProperties, securityFolder.toFile(), () -> { });

        assertSame(published, boot.provenance());
    }

    @Test
    void theMaskedSummarySpellsOutThreeSortedNamesAndCountsTheRest() {
        String summary = HarmonyConfigBoot.maskedSettingsSummary(
                List.of("smp.e", "smp.c", "smp.a", "smp.d", "smp.b"));

        assertEquals(HarmonyConfigBoot.MASKED_PREFIX + " [5]: [smp.a, smp.b, smp.c, +2 more]. "
                + HarmonyConfigBoot.MASKED_ACTION, summary);
    }

    @Test
    void theMaskedSummaryNamesEveryRowWhenThreeOrFewerAreMasked() {
        assertEquals(HarmonyConfigBoot.MASKED_PREFIX + " [2]: [smp.a, smp.b]. " + HarmonyConfigBoot.MASKED_ACTION,
                HarmonyConfigBoot.maskedSettingsSummary(List.of("smp.b", "smp.a")));
    }

    @Test
    void theMaskedSummaryKeepsItsWordingAndCountWithinTheCharacterCapUnderLongNames() {
        // only the sample text is cut: the prefix, the count, the omitted-name indication and the
        // action survive, so the operator still reads what happened and how many rows it touched
        List<String> longNames = List.of("smp.a." + "x".repeat(300), "smp.b." + "y".repeat(300),
                "smp.c." + "z".repeat(300), "smp.d");

        String summary = HarmonyConfigBoot.maskedSettingsSummary(longNames);

        assertEquals(HarmonyConfigBoot.SUMMARY_CHARACTER_CAP, summary.length());
        assertTrue(summary.startsWith(HarmonyConfigBoot.MASKED_PREFIX + " [4]: [smp.a."), summary);
        assertTrue(summary.endsWith("..., +1 more]. " + HarmonyConfigBoot.MASKED_ACTION), summary);
    }

    @Test
    void theCensusLineSortsTheNamesAndRendersTheContract() {
        // deliberately unsorted input: the composer owns the ordering. The digest literal pins the
        // rendered line for this input, so a change of its format or of what the digest covers fails here
        Map<String, String> variables = new LinkedHashMap<>();
        variables.put("HARMONY_TLS_ENABLED", "true");
        variables.put("HARMONY_DB_URL", "jdbc:mysql://db/harmony");

        assertEquals("operator config: 2 vars [HARMONY_DB_URL HARMONY_TLS_ENABLED] digest c0e3b4105183",
                HarmonyConfigBoot.operatorConfigLine(variables));
    }

    @Test
    void theCensusLineExcludesPerNodeVariablesFromTheNamesAndTheDigest() {
        Map<String, String> withNodeId = Map.of(
                "HARMONY_DB_URL", "jdbc:mysql://db/harmony",
                "HARMONY_TLS_ENABLED", "true",
                "HARMONY_NODE_ID", "node1");
        Map<String, String> withoutNodeId = Map.of(
                "HARMONY_DB_URL", "jdbc:mysql://db/harmony",
                "HARMONY_TLS_ENABLED", "true");

        // identically configured nodes must render identical lines
        assertEquals(HarmonyConfigBoot.operatorConfigLine(withoutNodeId),
                HarmonyConfigBoot.operatorConfigLine(withNodeId));
    }

    @Test
    void theCensusDigestIsDeterministicAndTracksTheValues() {
        String line = HarmonyConfigBoot.operatorConfigLine(Map.of("HARMONY_DB_URL", "jdbc:a"));

        assertEquals(line, HarmonyConfigBoot.operatorConfigLine(Map.of("HARMONY_DB_URL", "jdbc:a")));
        assertNotEquals(line, HarmonyConfigBoot.operatorConfigLine(Map.of("HARMONY_DB_URL", "jdbc:b")));
    }

    @Test
    void theCensusLineRendersTheEmptySet() {
        assertEquals("operator config: 0 vars [] digest e3b0c44298fc",
                HarmonyConfigBoot.operatorConfigLine(Map.of()));
    }

    private void publish(HarmonyProvenance provenance) {
        HarmonyProvenance.publishBootProvenance(provenance);
    }

    /** No line of the masked-rows report at all: the suppression is asserted at the logger, not at a formatter. */
    private void assertNothingReported() {
        List<String> reportLines = emittedLog.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.startsWith(HarmonyConfigBoot.MASKED_PREFIX))
                .toList();
        assertTrue(reportLines.isEmpty(), "nothing is masked, so nothing may be reported, got " + reportLines);
    }

    /**
     * The administrator step of the pass, on an installation that already has one: it runs in a
     * transaction of its own, takes the cross-node lock as that transaction's first statement, finds
     * the administrator and writes nothing. That lock query is where the pass record observes that
     * the step ran, because it is the step's own first statement and nothing else in the pass takes
     * a native query.
     */
    @SuppressWarnings("unchecked")
    private void stageAnInstallationThatAlreadyHasItsAdministrator() {
        Query lock = mock(Query.class);
        when(entityManager.createNativeQuery(anyString())).thenAnswer(invocation -> {
            passRecord.add("admin");
            return lock;
        });
        when(lock.setParameter(anyString(), any())).thenReturn(lock);
        when(lock.getResultList()).thenReturn(List.of(HarmonyLockRegistry.INITIAL_ADMIN_ACCOUNT));

        DBUser administrator = new DBUser();
        administrator.setActive(true);
        TypedQuery<DBUser> administrators = mock(TypedQuery.class);
        when(entityManager.createNamedQuery(QueryNames.QUERY_USER_BY_APPLICATION_ROLES, DBUser.class))
                .thenReturn(administrators);
        when(administrators.setParameter(anyString(), any())).thenReturn(administrators);
        when(administrators.getResultList()).thenReturn(List.of(administrator));
    }

    /**
     * The store the pass reads: the rows the provisioning and the administrator step consult, and
     * the stored names the report reads after the rebuild, which is where the pass record observes
     * that the report ran.
     */
    @SuppressWarnings("unchecked")
    private void stageStore(String... storedPropertyNames) {
        TypedQuery<String> names = mock(TypedQuery.class);
        when(entityManager.createNamedQuery("DBConfiguration.getAllPropertyNames", String.class)).thenReturn(names);
        when(names.getResultList()).thenAnswer(invocation -> {
            passRecord.add("report");
            return List.of(storedPropertyNames);
        });

        TypedQuery<DBConfiguration> rows = mock(TypedQuery.class);
        when(entityManager.createNamedQuery("DBConfiguration.getAll", DBConfiguration.class)).thenReturn(rows);
        when(rows.getResultList()).thenReturn(storedRows.entrySet().stream()
                .map(entry -> row(entry.getKey(), entry.getValue())).toList());
    }

    private static HarmonyProvenance noFeeds() {
        return new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of());
    }

    /**
     * One feed on {@code upstreamKey} through {@code channel}: the bootstrap published the value
     * under the key's carrier, and the index of the channel lists the variable that fed it with the
     * key. A raw feed is the carrier spelling present with no index entry at all, and a default feed
     * is the published carrier under a variable the default index names, present at its default.
     */
    private static HarmonyProvenance feedOn(Channel channel, String upstreamKey, String value) {
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put(HarmonyEnvironmentNames.publishedName(upstreamKey), value);
        if (channel == Channel.RAW) {
            return new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), environment);
        }
        environment.put(FEED_VARIABLE, value);
        return new HarmonyProvenance(indexes(channel, FEED_VARIABLE, upstreamKey), environment);
    }

    /** The index of the channel listing one variable with the key it fed, a legacy entry under a deprecated alias. */
    private static Indexes indexes(Channel channel, String variable, String upstreamKey) {
        String entry = variable + ":" + upstreamKey;
        return switch (channel) {
            case OPERATOR -> HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.OPERATOR_INDEX, entry));
            case DERIVED -> HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.DERIVED_INDEX, entry));
            case LEGACY -> HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.LEGACY_INDEX, "OLD_" + variable + ":" + entry));
            case DEFAULT -> HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.DEFAULT_INDEX, entry));
            case RAW -> HarmonyProvenance.parseIndexes(Map.of());
        };
    }

    private static HarmonyProvenance operatorFeedOnEach(Map<String, String> valueByUpstreamKey) {
        StringBuilder entries = new StringBuilder();
        Map<String, String> environment = new LinkedHashMap<>();
        for (Map.Entry<String, String> feed : valueByUpstreamKey.entrySet()) {
            String variable = "HARMONY_" + feed.getKey().replace('.', '_').toUpperCase(Locale.ROOT);
            entries.append(variable).append(':').append(feed.getKey()).append(' ');
            environment.put(variable, feed.getValue());
            environment.put(HarmonyEnvironmentNames.publishedName(feed.getKey()), feed.getValue());
        }
        return new HarmonyProvenance(
                HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.OPERATOR_INDEX, entries.toString())), environment);
    }

    private static DBConfiguration row(String property, String value) {
        DBConfiguration configuration = new DBConfiguration();
        configuration.setProperty(property);
        configuration.setValue(value);
        configuration.setCreatedOn(OffsetDateTime.now());
        configuration.setLastUpdatedOn(configuration.getCreatedOn());
        return configuration;
    }

    private static Logger componentLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyConfigBoot.class);
    }
}
