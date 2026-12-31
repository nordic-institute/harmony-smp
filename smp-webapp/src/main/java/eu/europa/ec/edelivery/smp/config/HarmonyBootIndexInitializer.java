package eu.europa.ec.edelivery.smp.config;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import eu.europa.ec.edelivery.smp.logging.SMPLogger;
import eu.europa.ec.edelivery.smp.logging.SMPLoggerFactory;
import jakarta.servlet.ServletContext;
import org.springframework.core.annotation.Order;
import org.springframework.web.WebApplicationInitializer;

import static org.springframework.core.Ordered.HIGHEST_PRECEDENCE;

/**
 * Reads the resolved Harmony environment into the application before anything reads configuration.
 * An {@code @Order(HIGHEST_PRECEDENCE)} {@link WebApplicationInitializer} runs before
 * {@code SMPWebApplicationInitializer} (no {@code @Order}, sorts last), so the boot provenance is
 * published before the SMP environment is initialized.
 *
 * <p>It demands the resolve sentinel, parses the five class indexes once and publishes the
 * provenance the rest of the boot reads, so the locks shown in the console and the ladder the
 * configuration resolves through come from the same reading of the environment. It seeds nothing:
 * the bootstrap already published every fed key under its carrier in the environment, where
 * {@code SMPEnvironmentProperties} reads the properties needed before the database exists.
 */
@Order(HIGHEST_PRECEDENCE)
public final class HarmonyBootIndexInitializer implements WebApplicationInitializer {

    private static final SMPLogger LOG = SMPLoggerFactory.getLogger(HarmonyBootIndexInitializer.class);

    @Override
    public void onStartup(ServletContext servletContext) {
        HarmonyProvenance provenance = HarmonyProvenance.fromIndexes(System.getenv());
        HarmonyProvenance.publishBootProvenance(provenance);
        LOG.info("Harmony boot indexes: published the provenance of [{}] operator variables before SMP environment"
                + " initialization", provenance.operatorVariables().size());
    }
}
