package eu.europa.ec.edelivery.smp.data.dao;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.apache.commons.io.FileUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

public final class HarmonyTestInstallation {

    /** The folder the test contexts point the security folder property at. */
    public static final Path SECURITY_FOLDER = Paths.get("target", "smp");

    /**
     * The keystore fixtures (encryption key, keystore, truststore) the seeded store rows reference.
     */
    public static final Path FIXTURE_FOLDER = Paths.get("src", "test", "resources", "keystores");

    /**
     * The embedded store the contexts connect to by default. It runs in MySQL compatibility mode
     * because the deployed Harmony body executed below is written for the engine the platform
     * deploys on, and a fixture does not get to rewrite a shipped body to suit itself.
     */
    private static final String EMBEDDED_URL = "jdbc:h2:file:./target/DomiSmpTestDb;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=TRUE;AUTO_SERVER=TRUE;Mode=MySQL";
    private static final String EMBEDDED_USERNAME = "smp";
    private static final String EMBEDDED_PASS = "smp";
    private static final String EMBEDDED_DRIVER = "org.h2.Driver";
    private static final String EMBEDDED_DIALECT = "org.hibernate.dialect.H2Dialect";

    /**
     * Where the integration suite points when a runner asks it to run against a real engine instead
     * of the embedded store. The default is unchanged and stays the embedded store, which is what
     * every ordinary build uses. The witness is selected only when a runner hands over a JDBC URL,
     * and then the integration suite runs against the schema a deployment receives.
     *
     * <p>The connection details ride system properties because they are not secret and a runner
     * varies them per engine. The password does not: it travels through the environment, so it
     * never appears in a process listing or in a build log.
     */
    private static final String WITNESS_URL_PROPERTY = "harmony.witness.jdbc.url";
    private static final String WITNESS_USERNAME_PROPERTY = "harmony.witness.jdbc.username";
    private static final String WITNESS_DRIVER_PROPERTY = "harmony.witness.jdbc.driver";
    private static final String WITNESS_DIALECT_PROPERTY = "harmony.witness.jdbc.dialect";
    private static final String WITNESS_PASSWORD_VARIABLE = "HARMONY_WITNESS_DB_PASSWORD";

    public static final int LOCK_WAIT_MILLISECONDS = 30_000;
    public static final int ENGINE_DEFAULT_LOCK_TIMEOUT_MILLISECONDS = 1_000;

    private static final String SEED_SCRIPT = "basic_conf_data-h2.sql";

    /** The per-test cleanup of this module, which the witness staging runs before it seeds. */
    private static final String CLEANUP_SCRIPT = "cleanup-database.sql";

    /**
     * The deployed body that owns the lock table, read from the database distribution artifact so
     * the embedded store gets the same definition the platform installs.
     */
    private static final String LOCK_REGISTRY_BODY = "db/migrations/3.0.0-harmony-tables.sql";

    private static final String LOCK_REGISTRY_TABLE = "HARMONY_SMP_LOCK";

    private HarmonyTestInstallation() {
    }

    /** True when a runner has pointed the integration suite at a real engine. */
    public static boolean isWitnessSelected() {
        return witnessProperty(WITNESS_URL_PROPERTY).isPresent();
    }

    /**
     * The setting is persistent on this shared file database, so a widened wait must not outlive
     * the one case that needs it: a genuine contention bug elsewhere should still fail fast.
     */
    public static void setEngineLockTimeout(EntityManagerFactory entityManagerFactory, int milliseconds) {
        if (isWitnessSelected()) {
            // the run gives the engine a bound of its own, wider than anything these cases hold
            return;
        }
        EntityManager entityManager = entityManagerFactory.createEntityManager();
        try {
            var transaction = entityManager.getTransaction();
            transaction.begin();
            entityManager.createNativeQuery("SET DEFAULT_LOCK_TIMEOUT " + milliseconds).executeUpdate();
            transaction.commit();
        } finally {
            entityManager.close();
        }
    }

    public static String databaseUrl() {
        return witnessProperty(WITNESS_URL_PROPERTY).orElse(EMBEDDED_URL);
    }

    public static String databaseUsername() {
        return isWitnessSelected() ? required(WITNESS_USERNAME_PROPERTY) : EMBEDDED_USERNAME;
    }

    /**
     * An empty environment value is a legitimate answer for an engine started without a password,
     * so absence and emptiness are the same thing on the witness side.
     */
    public static String databasePassword() {
        return isWitnessSelected()
                ? Optional.ofNullable(System.getenv(WITNESS_PASSWORD_VARIABLE)).orElse("")
                : EMBEDDED_PASS;
    }

    public static String databaseDriver() {
        return isWitnessSelected() ? required(WITNESS_DRIVER_PROPERTY) : EMBEDDED_DRIVER;
    }

    public static String databaseDialect() {
        return isWitnessSelected() ? required(WITNESS_DIALECT_PROPERTY) : EMBEDDED_DIALECT;
    }

    private static Optional<String> witnessProperty(String name) {
        return Optional.ofNullable(System.getProperty(name)).filter(value -> !value.isBlank());
    }

    private static String required(String name) {
        return witnessProperty(name).orElseThrow(() -> new IllegalStateException(
                "the witness datasource is selected but [" + name + "] carries no value"));
    }

    /**
     * Stages a complete provisioned install before any Spring context exists: the keystore fixtures
     * in the security folder and the matching security rows in the shared test database.
     *
     * <p>Both halves are needed, and needed together. The boot provisioning reads the security rows
     * as the durable record of a completed install, because the store passwords live in them, and
     * it refuses every half state: rows whose store files are missing, and store files without
     * their rows. The per-test seeding runs only once a context exists, which is too late for the
     * first context of a clean build, so every test base calls this from its static initialiser.
     *
     * <p>Staging both halves is also what makes the material deterministic. A boot that found
     * neither half would provision its own, with a fresh random encryption key and fresh random
     * store passwords on every build, while the tests assert against the fixture material. With the
     * rows and both store files in place the boot skips the generation entirely, never takes the
     * generation lock, and leaves the fixtures byte for byte as they are.
     *
     * <p>Safe to call from several static initialisers within one JVM: every call leaves the same
     * staged state behind.
     */
    public static void provision() {
        try {
            FileUtils.copyDirectory(FIXTURE_FOLDER.toFile(), SECURITY_FOLDER.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to stage the test security folder ["
                    + SECURITY_FOLDER + "] from the keystore fixtures [" + FIXTURE_FOLDER + "]", e);
        }
        stageSecurityRows();
        HarmonyProvenance.publishBootProvenance(HarmonyProvenance.fromIndexes(System.getenv()));
    }

    /**
     * The row half of the staging. The two stores take it differently because they are shared
     * differently.
     *
     * <p>A real engine serves every module of the reactor in turn, so the rows found there may be
     * another module's, and booting on them against this module's store files is exactly the half
     * state the provisioning refuses. The staging therefore clears the store the way every test of
     * this module does, through the same cleanup script, and seeds its own rows on every call. A
     * later call from another static initialiser lands between test classes, where the next test's
     * own cleanup is about to run anyway. The cleanup removes rows only: the schema, the changelog
     * ledger and the lock registry the deployed graph installed stay as they are.
     *
     * <p>The embedded store is this module's alone and fresh on every build. There the staging also
     * builds the two tables a context needs before Hibernate has run: the configuration table,
     * which Hibernate later adopts in update mode, and the lock table, which it builds by executing
     * the deployed body that owns that table rather than by declaring a second definition of it
     * here. Its security rows are seeded when absent, and present rows are left to the per-test
     * {@code @Sql} lifecycle.
     */
    private static void stageSecurityRows() {
        try (Connection connection = DriverManager.getConnection(databaseUrl(), databaseUsername(), databasePassword())) {
            if (isWitnessSelected()) {
                executeScript(connection, CLEANUP_SCRIPT);
                executeScript(connection, SEED_SCRIPT);
                return;
            }
            try (Statement statement = connection.createStatement()) {
                // the webapp module stages its own test resources the same way, and both create the
                // same table
                statement.execute("CREATE TABLE IF NOT EXISTS SMP_CONFIGURATION ("
                        + "PROPERTY_NAME VARCHAR(512) NOT NULL, "
                        + "PROPERTY_VALUE VARCHAR(4000), "
                        + "DESCRIPTION VARCHAR(4000), "
                        + "CREATED_ON TIMESTAMP(6) WITH TIME ZONE NOT NULL, "
                        + "LAST_UPDATED_ON TIMESTAMP(6) WITH TIME ZONE NOT NULL, "
                        + "PRIMARY KEY (PROPERTY_NAME))");
                if (!tableExists(connection, LOCK_REGISTRY_TABLE)) {
                    executeScript(connection, LOCK_REGISTRY_BODY);
                }
                try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM SMP_CONFIGURATION"
                        + " WHERE PROPERTY_NAME IN"
                        + " ('encryption.key.filename', 'smp.keystore.password', 'smp.truststore.password')")) {
                    rows.next();
                    if (rows.getInt(1) > 0) {
                        return;
                    }
                }
                executeScript(connection, SEED_SCRIPT);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to seed the security configuration rows into ["
                    + databaseUrl() + "]", e);
        }
    }

    private static boolean tableExists(Connection connection, String table) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(null, null, table, null)) {
            return tables.next();
        }
    }

    private static void executeScript(Connection connection, String classpathLocation) {
        ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ClassPathResource(classpathLocation), StandardCharsets.UTF_8));
    }
}
