package eu.europa.ec.edelivery.smp.testutil;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

public final class EnvironmentAssumptions {

    private EnvironmentAssumptions() {
    }

    public static void assumeUnset(String... variables) {
        List<String> present = Arrays.stream(variables).filter(name -> Objects.nonNull(System.getenv(name))).toList();
        assumeTrue(present.isEmpty(), () -> "skipped: this JVM's environment sets " + present
                + ", which the tool under test would read");
    }
}
