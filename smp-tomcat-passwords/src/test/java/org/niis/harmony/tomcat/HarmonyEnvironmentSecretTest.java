package org.niis.harmony.tomcat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyEnvironmentSecretTest {

    @TempDir
    Path tempDir;

    private Path secretFile(String content) throws IOException {
        Path file = tempDir.resolve("secret.txt");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void theVariableWinsOverItsFileCompanion() {
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(Map.of(
                "DB_PASSWORD", "fromEnvironment",
                "DB_PASSWORD_FILE", "/nonexistent/never-read"));

        assertEquals("fromEnvironment", secrets.read("DB_PASSWORD"));
    }

    @Test
    void anEmptyVariableIsStillTheVariablesAnswer() {
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(Map.of(
                "DB_PASSWORD", "",
                "DB_PASSWORD_FILE", "/nonexistent/never-read"));

        assertEquals("", secrets.read("DB_PASSWORD"));
    }

    @Test
    void theFileCompanionIsReadWithEveryTrailingLineTerminatorStripped() throws IOException {
        for (String content : new String[]{"s3cret\n", "s3cret\r\n", "s3cret\n\n", "s3cret\n\r", "s3cret"}) {
            assertEquals("s3cret",
                    new HarmonyEnvironmentSecret(Map.of("DB_PASSWORD_FILE", secretFile(content).toString()))
                            .read("DB_PASSWORD"), content);
        }
    }

    @Test
    void interiorLineBreaksAreValueContent() throws IOException {
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(
                Map.of("DB_PASSWORD_FILE", secretFile("line1\nline2\n\n").toString()));

        assertEquals("line1\nline2", secrets.read("DB_PASSWORD"));
    }

    @Test
    void aFileOfTerminatorsAloneReadsAsTheEmptyPassword() throws IOException {
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(
                Map.of("DB_PASSWORD_FILE", secretFile("\n\n").toString()));

        assertEquals("", secrets.read("DB_PASSWORD"));
    }

    @Test
    void aPasswordOfHostileCharactersArrivesByteForByte() throws IOException {
        String hostile = "A1a 'single \"double $dollar `tick \\back ${SOME_VARIABLE} end";
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(
                Map.of("DB_PASSWORD_FILE", secretFile(hostile + "\n").toString()));

        assertEquals(hostile, secrets.read("DB_PASSWORD"));
    }

    @Test
    void neitherFormSetAnswersAbsent() {
        assertNull(new HarmonyEnvironmentSecret(Map.of()).read("DB_PASSWORD"));
    }

    @Test
    void anUnreadablePointerRefusesNamingTheVariableAndThePath() {
        String absent = tempDir.resolve("absent.txt").toString();
        HarmonyEnvironmentSecret secrets = new HarmonyEnvironmentSecret(Map.of("DB_PASSWORD_FILE", absent));

        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> secrets.read("DB_PASSWORD"));

        assertTrue(refusal.getMessage().contains("DB_PASSWORD_FILE"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(absent), refusal.getMessage());
    }
}
