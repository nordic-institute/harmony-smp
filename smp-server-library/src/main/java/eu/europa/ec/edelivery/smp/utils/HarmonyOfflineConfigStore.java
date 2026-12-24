package eu.europa.ec.edelivery.smp.utils;

import eu.europa.ec.edelivery.smp.config.env.HarmonyEnvironmentSecret;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/** Database access for configuration tools running outside the application context. */
final class HarmonyOfflineConfigStore {

    static final String DATABASE_URL_OPTION = "--db-url";
    static final String DATABASE_USER_OPTION = "--db-user";
    private static final String DATABASE_PASSWORD_VARIABLE = "HARMONY_DB_PASSWORD";

    private HarmonyOfflineConfigStore() {
    }

    static String readPassword() {
        return new HarmonyEnvironmentSecret(System::getenv).read(DATABASE_PASSWORD_VARIABLE);
    }

    static Connection open(HarmonyCommandLine commandLine, String password) throws SQLException {
        return DriverManager.getConnection(commandLine.value(DATABASE_URL_OPTION),
                commandLine.value(DATABASE_USER_OPTION), password);
    }

    static Map<String, String> readRows(Connection connection) throws SQLException {
        Map<String, String> rows = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT PROPERTY_NAME, PROPERTY_VALUE FROM SMP_CONFIGURATION")) {
            while (result.next()) {
                rows.put(result.getString(1), result.getString(2));
            }
        }
        return rows;
    }
}
