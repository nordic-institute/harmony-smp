package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentNames;
import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.data.model.DBConfiguration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.KEYSTORE_TYPE;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_FILENAME;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_PASSWORD;
import static eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum.TRUSTSTORE_TYPE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class HarmonySecurityMaterialFixture {

    /** The operator variable behind each fed property, which is the name a refusal has to name. */
    private static final Map<String, String> OPERATOR_VARIABLES = Map.of(
            KEYSTORE_PASSWORD.getProperty(), "HARMONY_IDENTITY_KEYSTORE_PASSWORD",
            TRUSTSTORE_PASSWORD.getProperty(), "HARMONY_IDENTITY_TRUSTSTORE_PASSWORD",
            KEYSTORE_TYPE.getProperty(), "HARMONY_IDENTITY_KEYSTORE_TYPE",
            TRUSTSTORE_TYPE.getProperty(), "HARMONY_IDENTITY_TRUSTSTORE_TYPE",
            KEYSTORE_FILENAME.getProperty(), "HARMONY_IDENTITY_KEYSTORE_PATH",
            TRUSTSTORE_FILENAME.getProperty(), "HARMONY_IDENTITY_TRUSTSTORE_PATH");

    private HarmonySecurityMaterialFixture() {
    }

    static HarmonyProvenance provenance(Map<String, String> feeds, Map<String, String> nativeFeeds) {
        StringBuilder entries = new StringBuilder();
        Map<String, String> environment = new LinkedHashMap<>(nativeFeeds);
        for (Map.Entry<String, String> feed : feeds.entrySet()) {
            String variable = OPERATOR_VARIABLES.get(feed.getKey());
            entries.append(variable).append(':').append(feed.getKey()).append(' ');
            // the bootstrap publishes the carrier beside the HARMONY name it translated
            environment.put(variable, feed.getValue());
            environment.put(HarmonyEnvironmentNames.publishedName(feed.getKey()), feed.getValue());
        }
        return new HarmonyProvenance(
                HarmonyProvenance.parseIndexes(Map.of(HarmonyProvenance.OPERATOR_INDEX, entries.toString())), environment);
    }

    /**
     * Backs the row writer and the reads with one shared store. The fresh read of a unit reports
     * what a peer committed, which is what the re-decision under the lock relies on, and the
     * locking find answers the refresh alone.
     */
    @SuppressWarnings("unchecked")
    static void stubStoredRows(EntityManager entityManager, Map<String, DBConfiguration> committedRows) {
        TypedQuery<DBConfiguration> rows = mock(TypedQuery.class);
        when(entityManager.createNamedQuery("DBConfiguration.getAll", DBConfiguration.class)).thenReturn(rows);
        when(rows.getResultList()).thenAnswer(invocation -> List.copyOf(committedRows.values()));
        when(entityManager.merge(any(DBConfiguration.class))).thenAnswer(invocation -> {
            DBConfiguration row = invocation.getArgument(0);
            committedRows.put(row.getProperty(), row);
            return row;
        });
        when(entityManager.find(any(), any(), eq(LockModeType.PESSIMISTIC_WRITE)))
                .thenAnswer(invocation -> committedRows.get(invocation.getArgument(1, String.class)));
    }

    static String storedValue(Map<String, DBConfiguration> committedRows, SMPPropertyEnum property) {
        DBConfiguration row = committedRows.get(property.getProperty());
        return row == null ? null : row.getValue();
    }
}
