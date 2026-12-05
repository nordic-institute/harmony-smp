package eu.europa.ec.edelivery.smp.config;

import ch.qos.logback.classic.LoggerContext;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import jakarta.servlet.ServletContextEvent;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.ContextLoaderListener;

/**
 * Ends the JVM when the application context cannot be initialized. Tomcat keeps serving a web
 * application whose context failed to start, with a connector that answers and no application
 * behind it, and an orchestrator or a service manager sees a running process. This listener runs
 * once per context: a refusal raised by the configuration boot, or any other failure of the
 * context, stops the logging system so every line is flushed and ends the process with a nonzero
 * code, which the container's supervisor and the service unit report honestly.
 */
public final class HarmonyContextLoaderListener extends ContextLoaderListener {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyContextLoaderListener.class);

    @Override
    public void contextInitialized(ServletContextEvent event) {
        try {
            super.contextInitialized(event);
        } catch (RuntimeException | Error failure) {
            LOG.error("The application context could not be initialized. The SMP stops so the platform can report the failure.", failure);
            stopLogging();
            System.exit(1);
        }
    }

    private static void stopLogging() {
        try {
            if (LoggerFactory.getILoggerFactory() instanceof LoggerContext loggerContext) {
                loggerContext.stop();
            }
        } catch (RuntimeException failure) {
            failure.printStackTrace();
        }
    }
}
