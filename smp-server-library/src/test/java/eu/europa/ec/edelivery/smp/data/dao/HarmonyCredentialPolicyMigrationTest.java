package eu.europa.ec.edelivery.smp.data.dao;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.DriverManager;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyCredentialPolicyMigrationTest {

    @Test
    void credentialPolicyMigrationPreservesHistoricalMeaning() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE SMP_CREDENTIAL (ID BIGINT PRIMARY KEY, CREDENTIAL_TYPE VARCHAR(64), EXPIRE_ON TIMESTAMP)");
            statement.execute("CREATE TABLE SMP_CREDENTIAL_AUD (ID BIGINT, REV INT, CREDENTIAL_TYPE VARCHAR(64), EXPIRE_ON TIMESTAMP)");
            statement.execute("INSERT INTO SMP_CREDENTIAL VALUES (1, 'USERNAME_PASSWORD', NULL),"
                    + " (2, 'USERNAME_PASSWORD', '2020-01-01 00:00:00'), (3, 'ACCESS_TOKEN', NULL)");
            statement.execute("INSERT INTO SMP_CREDENTIAL_AUD SELECT ID, 1, CREDENTIAL_TYPE, EXPIRE_ON FROM SMP_CREDENTIAL");

            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migrations/3.0.0-credential-policy.sql"));

            try (var rows = statement.executeQuery("SELECT ID, CHANGE_REQUIRED FROM SMP_CREDENTIAL ORDER BY ID")) {
                for (long id = 1; id <= 3; id++) {
                    assertTrue(rows.next());
                    assertEquals(id, rows.getLong(1));
                    assertEquals(id == 1, rows.getBoolean(2));
                    assertFalse(rows.wasNull());
                }
                assertFalse(rows.next());
            }
            try (var rows = statement.executeQuery("SELECT CHANGE_REQUIRED FROM SMP_CREDENTIAL_AUD ORDER BY ID")) {
                for (int i = 0; i < 3; i++) {
                    assertTrue(rows.next());
                    assertNull(rows.getObject(1));
                }
                assertFalse(rows.next());
            }
        }
    }
}
