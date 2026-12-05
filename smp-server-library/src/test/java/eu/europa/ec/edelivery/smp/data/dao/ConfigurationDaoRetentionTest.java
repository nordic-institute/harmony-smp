package eu.europa.ec.edelivery.smp.data.dao;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentNames;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.config.init.HarmonyConfigBoot;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.SMP_INSTANCE_NAME;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyBootProvenanceFixture.captureBootProvenance;
import static eu.europa.ec.edelivery.smp.testutil.HarmonyLogAssertions.assertLogged;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurationDaoRetentionTest extends AbstractBaseDao {

    private static final String PROPERTY = SMP_INSTANCE_NAME.getProperty();
    private static final String VARIABLE = "HARMONY_INSTANCE_NAME";
    private static final String STORED_VALUE = "console-chosen-name";
    private static final String DEPLOYMENT_VALUE = "deployment-declared-name";
    /** The frozen operator-facing prefix of the report line. */
    private static final String MASKED_LINE_PREFIX = "Saved settings overridden by deployment configuration";

    @Autowired
    private ConfigurationDao configurationDao;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @PersistenceUnit
    private EntityManagerFactory entityManagerFactory;

    private ListAppender<ILoggingEvent> emittedLog;
    private HarmonyProvenance publishedBeforeTest;
    private Object bootBeforeTest;

    @BeforeEach
    void stageTheContextBoot() throws IOException {
        resetKeystore();
        // the context's own first boot, so every case starts from a published snapshot
        configurationDao.reloadPropertiesFromDatabase();
        publishedBeforeTest = captureBootProvenance();
        bootBeforeTest = ReflectionTestUtils.getField(configurationDao, "harmonyConfigBoot");

        emittedLog = new ListAppender<>();
        emittedLog.start();
        bootLogger().addAppender(emittedLog);
    }

    @AfterEach
    void restoreTheContextBoot() {
        bootLogger().detachAppender(emittedLog);
        HarmonyProvenance.publishBootProvenance(publishedBeforeTest);
        ReflectionTestUtils.setField(configurationDao, "harmonyConfigBoot", bootBeforeTest);
        ReflectionTestUtils.setField(configurationDao, "initialized", false);
        configurationDao.reloadPropertiesFromDatabase();
    }

    @Test
    void aStoredRowUnderAGoverningFeedSurvivesTheBootAndTheFeedIsServed() {
        configurationDao.setPropertyToDatabase(SMP_INSTANCE_NAME, STORED_VALUE, null);

        bootUnder(operatorFeed(DEPLOYMENT_VALUE));

        assertEquals(DEPLOYMENT_VALUE, configurationDao.getCachedProperty(SMP_INSTANCE_NAME));
        Optional<DBConfiguration> row = configurationDao.findConfigurationProperty(PROPERTY);
        assertTrue(row.isPresent(), "the masked row must survive the boot");
        assertEquals(STORED_VALUE, row.get().getValue());
        assertLogged(emittedLog, Level.INFO, MASKED_LINE_PREFIX + " [1]: [" + PROPERTY + "]. ");
    }

    @Test
    void withdrawingTheFeedRevealsTheStoredValueAtTheNextBoot() {
        configurationDao.setPropertyToDatabase(SMP_INSTANCE_NAME, STORED_VALUE, null);
        bootUnder(operatorFeed(DEPLOYMENT_VALUE));
        assertEquals(DEPLOYMENT_VALUE, configurationDao.getCachedProperty(SMP_INSTANCE_NAME));
        emittedLog.list.clear();

        bootUnder(new HarmonyProvenance(HarmonyProvenance.parseIndexes(Map.of()), Map.of()));

        assertEquals(STORED_VALUE, configurationDao.getCachedProperty(SMP_INSTANCE_NAME));
        List<String> reportLines = emittedLog.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.startsWith(MASKED_LINE_PREFIX))
                .toList();
        assertTrue(reportLines.isEmpty(), "nothing is masked after the withdrawal, got " + reportLines);
    }

    /**
     * Runs a fresh boot pass under {@code provenance} through the dao's own initialization, the way
     * a new JVM does: a new pass holder on the dao and the published snapshot cleared.
     */
    private void bootUnder(HarmonyProvenance provenance) {
        HarmonyProvenance.publishBootProvenance(provenance);
        ReflectionTestUtils.setField(configurationDao, "harmonyConfigBoot",
                new HarmonyConfigBoot(transactionManager, entityManagerFactory));
        ReflectionTestUtils.setField(configurationDao, "initialized", false);
        configurationDao.prepareConfiguration();
    }

    /** The operator variable present with its value, and the carrier the bootstrap published under it. */
    private static HarmonyProvenance operatorFeed(String value) {
        return new HarmonyProvenance(
                HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.OPERATOR_INDEX, VARIABLE + ":" + PROPERTY)),
                Map.of(VARIABLE, value, HarmonyEnvironmentNames.publishedName(PROPERTY), value));
    }

    private static Logger bootLogger() {
        return (Logger) LoggerFactory.getLogger(HarmonyConfigBoot.class);
    }
}
