package org.niis.harmony.tomcat;

import org.apache.tomcat.dbcp.dbcp2.BasicDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.naming.RefAddr;
import javax.naming.Reference;
import javax.naming.StringRefAddr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyEnvironmentPasswordDataSourceFactoryTest {

    private static final String HOSTILE_PASSWORD = "A1a 'single \"double $dollar `tick \\back ${SOME_VARIABLE} end";

    @TempDir
    Path tempDir;

    private Reference dataSourceReference(String... addressPairs) {
        Reference reference = new Reference("javax.sql.DataSource");
        reference.add(new StringRefAddr("url", "jdbc:mysql://localhost:3306/unit"));
        reference.add(new StringRefAddr("username", "unit"));
        for (int index = 0; index < addressPairs.length; index += 2) {
            reference.add(new StringRefAddr(addressPairs[index], addressPairs[index + 1]));
        }
        return reference;
    }

    private static List<String> addressTypes(Reference reference) {
        return Collections.list(reference.getAll()).stream().map(RefAddr::getType).toList();
    }

    @Test
    void thePasswordIsInjectedFromTheEnvironmentByteForByte() throws Exception {
        Reference reference = dataSourceReference(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE, "DB_PASSWORD_VARIABLE");
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(
                Map.of("DB_PASSWORD_VARIABLE", HOSTILE_PASSWORD));

        BasicDataSource dataSource = (BasicDataSource) factory.getObjectInstance(reference, null, null, null);

        assertEquals(HOSTILE_PASSWORD, dataSource.getPassword());
    }

    @Test
    void theStoredReferenceNeverLearnsThePassword() throws Exception {
        Reference reference = dataSourceReference(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE, "DB_PASSWORD_VARIABLE");
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(
                Map.of("DB_PASSWORD_VARIABLE", "db-secret"));

        factory.getObjectInstance(reference, null, null, null);

        List<String> types = addressTypes(reference);
        assertTrue(types.contains(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE),
                "the stored reference keeps its declaration");
        assertTrue(types.stream().noneMatch("password"::equals),
                "the stored reference never holds the password");
    }

    @Test
    void aReferenceWithoutTheVariableDelegatesUntouched() throws Exception {
        Reference reference = dataSourceReference();
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(Map.of());

        BasicDataSource dataSource = (BasicDataSource) factory.getObjectInstance(reference, null, null, null);

        assertNull(dataSource.getPassword());
    }

    @Test
    void anUnsetVariableInjectsNothing() throws Exception {
        Reference reference = dataSourceReference(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE, "DB_PASSWORD_VARIABLE");
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(Map.of());

        BasicDataSource dataSource = (BasicDataSource) factory.getObjectInstance(reference, null, null, null);

        assertNull(dataSource.getPassword());
    }

    @Test
    void aPasswordDeliveredAsAFileReachesThePool() throws Exception {
        Path passwordFile = tempDir.resolve("db.password");
        Files.writeString(passwordFile, HOSTILE_PASSWORD + "\n", StandardCharsets.UTF_8);
        Reference reference = dataSourceReference(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE, "DB_PASSWORD_VARIABLE");
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(
                Map.of("DB_PASSWORD_VARIABLE_FILE", passwordFile.toString()));

        BasicDataSource dataSource = (BasicDataSource) factory.getObjectInstance(reference, null, null, null);

        assertEquals(HOSTILE_PASSWORD, dataSource.getPassword());
    }

    @Test
    void aPointerThatCannotBeReadRefusesAtTheLookup() {
        String absent = tempDir.resolve("absent.password").toString();
        Reference reference = dataSourceReference(HarmonyEnvironmentPasswordDataSourceFactory.PASSWORD_VARIABLE, "DB_PASSWORD_VARIABLE");
        HarmonyEnvironmentPasswordDataSourceFactory factory = new HarmonyEnvironmentPasswordDataSourceFactory(
                Map.of("DB_PASSWORD_VARIABLE_FILE", absent));

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> factory.getObjectInstance(reference, null, null, null));

        assertTrue(refusal.getMessage().contains("DB_PASSWORD_VARIABLE_FILE"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(absent), refusal.getMessage());
    }
}
