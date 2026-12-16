package eu.europa.ec.edelivery.smp.config.init;

import eu.europa.ec.edelivery.smp.exceptions.SMPRuntimeException;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import eu.europa.ec.edelivery.smp.security.material.HarmonyFileWriter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageArgument.ERROR;
import static eu.europa.ec.edelivery.smp.exceptions.ErrorMessageType.CONFIGURATION;

/**
 * Writes generated credentials to an operator-readable file: a title, a blank line, then one
 * {@code Label: value} line per entry, owner-only, written through
 * {@link HarmonyFileWriter#writeAtomically}. This is the delivery channel for platform-generated
 * passwords, whose value is otherwise at rest only in its encrypted row, and only the path is
 * ever logged.
 */
public final class HarmonyInitialCredentialsFile {

    /**
     * The credential class of the security directory, where the deployment keeps delivered secrets.
     */
    public static final String CREDENTIALS_DIRECTORY_NAME = "credentials";

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyInitialCredentialsFile.class);

    private HarmonyInitialCredentialsFile() {
    }

    public static void write(Path target, String title, Map<String, String> entries) {
        StringBuilder body = new StringBuilder(title).append(System.lineSeparator()).append(System.lineSeparator());
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            body.append(entry.getKey()).append(": ").append(entry.getValue()).append(System.lineSeparator());
        }
        try {
            HarmonyFileWriter.writeAtomically(target, body.toString().getBytes(StandardCharsets.UTF_8),
                    HarmonyFileWriter.OWNER_ONLY);
            LOG.info("Generated credentials saved to [{}]", target);
        } catch (RuntimeException e) {
            throw new SMPRuntimeException(CONFIGURATION).addParam(ERROR,
                    "Could not write the credentials file [" + target + "]: " + e.getMessage());
        }
    }
}
