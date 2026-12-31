package eu.europa.ec.edelivery.smp.testutil;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.junit.jupiter.api.Assertions.assertTrue;

public final class HarmonyLogAssertions {

    private HarmonyLogAssertions() {
    }

    public static void assertLogged(ListAppender<ILoggingEvent> emittedLog, Level level, String fragment) {
        boolean present = emittedLog.list.stream()
                .anyMatch(event -> event.getLevel() == level && event.getFormattedMessage().contains(fragment));
        assertTrue(present, "expected a " + level + " log line containing [" + fragment + "], got "
                + emittedLog.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }
}
