package org.niis.harmony.tomcat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * One secret resolved out of the process environment: the value of the variable, else the content
 * of the file its {@code _FILE} companion names, else absent.
 *
 * <p>A password file is read as UTF-8 with every trailing line terminator stripped and interior
 * ones kept, so a companion's file of terminators alone reads as the empty password. A file that
 * cannot be read refuses loudly naming the path. Loaded by Tomcat's common class loader, this
 * code cannot depend on classes packaged only in the web application.
 */
final class HarmonyEnvironmentSecret {

    private static final String FILE_POINTER_SUFFIX = "_FILE";

    private final Map<String, String> environment;

    HarmonyEnvironmentSecret(Map<String, String> environment) {
        this.environment = environment;
    }

    String read(String variableName) {
        String value = environment.get(variableName);
        if (value != null) {
            return value;
        }
        String pointer = environment.get(variableName + FILE_POINTER_SUFFIX);
        if (pointer == null) {
            return null;
        }
        return readFile(Path.of(pointer), "declared by " + variableName + FILE_POINTER_SUFFIX);
    }

    /**
     * A password file's content under the byte contract above, the role naming the file in a
     * refusal.
     */
    static String readFile(Path file, String role) {
        try {
            return stripTrailingLineTerminators(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException readFailure) {
            throw new IllegalStateException("The password file [" + file + "] " + role
                    + " cannot be read. A password file that exists must be readable", readFailure);
        }
    }

    private static String stripTrailingLineTerminators(String content) {
        int end = content.length();
        while (end > 0 && (content.charAt(end - 1) == '\n' || content.charAt(end - 1) == '\r')) {
            end--;
        }
        return content.substring(0, end);
    }
}
