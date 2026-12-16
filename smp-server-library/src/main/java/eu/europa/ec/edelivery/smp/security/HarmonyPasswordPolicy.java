package eu.europa.ec.edelivery.smp.security;

import java.util.Optional;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/** The configurable character policy and the password hash's independent byte limit. */
public record HarmonyPasswordPolicy(Pattern pattern) {
    private static final int HASH_INPUT_LIMIT_BYTES = 72;

    public static HarmonyPasswordPolicy of(String regex) {
        return new HarmonyPasswordPolicy(Pattern.compile(regex));
    }

    public Optional<String> violation(String password) {
        if (pattern != null && !pattern.matcher(password).matches()) {
            return Optional.of("The password does not match the configured regular expression");
        }
        if (password.getBytes(UTF_8).length > HASH_INPUT_LIMIT_BYTES) {
            return Optional.of("The password exceeds " + HASH_INPUT_LIMIT_BYTES + " bytes in UTF-8");
        }
        return Optional.empty();
    }
}
