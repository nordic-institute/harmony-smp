package org.niis.harmony.tomcat;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.LifecycleEvent;
import org.apache.catalina.LifecycleListener;
import org.apache.catalina.Server;
import org.apache.catalina.Service;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Feeds the TLS store passwords to the connectors straight from the process environment instead
 * of through XML attributes. Attribute values pass through the configuration parser's property
 * substitution, which re-scans substituted text, so a password fed as an attribute cannot contain
 * a resolvable ${...} sequence: a password read here can, and reaches the connector byte for byte.
 *
 * <p>Declared on the Server element with the environment variable names as attributes: the jar
 * knows Tomcat, the XML knows the deployment's names. Each password is read through three rungs:
 * the variable's value, else the file its {@code _FILE} companion names, else the password file
 * the platform keeps beside the store the parsed configuration names, {@code <store>.password}.
 * The file forms are opened here, so the connector reads what only a file can carry without the
 * bytes ever standing in the environment. A file beside the store that is blank once its trailing
 * line terminators are stripped holds no password, as the platform never writes one. A password
 * set through no rung leaves the parsed configuration untouched.
 */
public final class HarmonyTlsPasswordsListener implements LifecycleListener {

    private static final String STORE_PASSWORD_SUFFIX = ".password";

    private final HarmonyEnvironmentSecret secrets;

    private String keystorePasswordVariable;

    private String truststorePasswordVariable;

    public HarmonyTlsPasswordsListener() {
        this(System.getenv());
    }

    HarmonyTlsPasswordsListener(Map<String, String> environment) {
        this.secrets = new HarmonyEnvironmentSecret(environment);
    }

    public void setKeystorePasswordVariable(String variableName) {
        this.keystorePasswordVariable = variableName;
    }

    public void setTruststorePasswordVariable(String variableName) {
        this.truststorePasswordVariable = variableName;
    }

    @Override
    public void lifecycleEvent(LifecycleEvent event) {
        if (!Lifecycle.BEFORE_INIT_EVENT.equals(event.getType())
                || !(event.getLifecycle() instanceof Server server)) {
            return;
        }
        for (Service service : server.findServices()) {
            for (Connector connector : service.findConnectors()) {
                for (SSLHostConfig sslHostConfig : connector.findSslHostConfigs()) {
                    apply(sslHostConfig);
                }
            }
        }
    }

    private void apply(SSLHostConfig sslHostConfig) {
        String truststorePassword = storePassword(truststorePasswordVariable, sslHostConfig.getTruststoreFile());
        if (truststorePassword != null) {
            sslHostConfig.setTruststorePassword(truststorePassword);
        }
        for (SSLHostConfigCertificate certificate : sslHostConfig.getCertificates()) {
            String keystorePassword = storePassword(keystorePasswordVariable, certificate.getCertificateKeystoreFile());
            if (keystorePassword != null) {
                certificate.setCertificateKeystorePassword(keystorePassword);
            }
        }
    }

    private String storePassword(String variableName, String storeFile) {
        if (variableName == null) {
            return null;
        }
        String declaredPassword = secrets.read(variableName);
        if (declaredPassword != null || storeFile == null) {
            return declaredPassword;
        }
        Path besideStore = Path.of(storeFile + STORE_PASSWORD_SUFFIX);
        if (!Files.isRegularFile(besideStore)) {
            return null;
        }
        String password = HarmonyEnvironmentSecret.readFile(besideStore, "beside the store");
        return password.isEmpty() ? null : password;
    }
}
