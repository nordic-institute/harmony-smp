package eu.europa.ec.edelivery.smp.config;

import eu.europa.ec.edelivery.smp.config.env.HarmonyProvenance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.web.WebApplicationInitializer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyBootIndexInitializerTest {

    @TempDir
    Path tempDir;

    @Test
    void theHarmonyInitializerSortsBeforeTheSmpInitializer() {
        // fails if a rebase gives SMPWebApplicationInitializer an order of its own: the provenance
        // would then be published after the configuration it governs was already read
        List<WebApplicationInitializer> initializers = new ArrayList<>(List.of(
                new SMPWebApplicationInitializer(),
                new HarmonyBootIndexInitializer()));

        AnnotationAwareOrderComparator.sort(initializers);

        assertSame(HarmonyBootIndexInitializer.class, initializers.get(0).getClass());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", ""})
    void theProvenanceIsPublishedFromTheIndexesForTheBootThatFollows(String sentinel) throws Exception {
        runBootProbe("resolved", Map.of(
                HarmonyProvenance.RESOLVE_SENTINEL, sentinel,
                HarmonyProvenance.OPERATOR_INDEX, "HARMONY_CLUSTER_ENABLED:smp.cluster.enabled",
                "HARMONY_CLUSTER_ENABLED", "true",
                "SMP_CLUSTER_ENABLED", "true"),
                Map.of(HarmonyProvenance.OPERATOR_INDEX, "invalid:entry:with:too:many:parts"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aJvmStartedOutsideTheResolvedEnvironmentStopsTheDeploymentEvenWithAJvmSentinel(boolean jvmSentinel)
            throws Exception {
        runBootProbe("missing-sentinel", Map.of(),
                jvmSentinel ? Map.of(HarmonyProvenance.RESOLVE_SENTINEL, "1") : Map.of());
    }

    private void runBootProbe(String scenario, Map<String, String> environment, Map<String, String> properties)
            throws Exception {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        properties.forEach((name, value) -> command.add("-D" + name + "=" + value));
        command.addAll(List.of("-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                HarmonyBootIndexInitializerProbe.class.getName(), scenario));
        properties.forEach((name, value) -> command.add(name + "=" + value));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().keySet().removeIf(name -> name.startsWith("HARMONY_")
                || name.startsWith("SMP_") || name.startsWith("smp.") || name.startsWith("smp_")
                || Set.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS").contains(name));
        builder.environment().putAll(environment);
        Path output = Files.createTempFile(tempDir, "boot-indexes-", ".log");
        Process process = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Boot probe timed out: " + output);
            String transcript = Files.readString(output, StandardCharsets.UTF_8);
            assertEquals(0, process.exitValue(), transcript);
            assertTrue(transcript.contains("BOOT_INDEXES_OK:" + scenario), transcript);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                assertTrue(process.waitFor(5, TimeUnit.SECONDS), "Boot probe did not terminate");
            }
        }
    }
}
