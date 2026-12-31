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

    private static final String DATABASE_URL_VARIABLE = "HARMONY_DB_URL";
    private static final String DATABASE_USER_VARIABLE = "HARMONY_DB_USER";
    private static final String DATABASE_PASSWORD_VARIABLE = "HARMONY_DB_PASSWORD";

    private HarmonyOfflineConfigStore() {
    }

    static Connection open(Map<String, String> environment) throws SQLException {
        String url = required(environment, DATABASE_URL_VARIABLE);
        String user = required(environment, DATABASE_USER_VARIABLE);
        String password = new HarmonyEnvironmentSecret(environment::get).read(DATABASE_PASSWORD_VARIABLE);
        return DriverManager.getConnection(url, user, password);
    }

    private static String required(Map<String, String> environment, String variable) {
        String value = environment.get(variable);
        if (value == null) {
            throw new IllegalStateException("The resolved environment does not carry " + variable
                    + ", which the connection to the configuration store needs.");
        }
        return value;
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
