package eu.europa.ec.edelivery.smp.security.material;

import eu.europa.ec.edelivery.smp.config.enums.SMPPropertyEnum;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HarmonyPasswordGeneratorTest {

    /** Enough generations that a class floor left to chance shows up rather than hiding. */
    private static final int SAMPLE = 2000;

    /**
     * The policy the application enforces on a password a user sets. A generated password is held
     * to it too, because the accounts the platform creates are the ones an operator logs in with.
     */
    private static Pattern shippedPasswordPolicy() {
        return Pattern.compile(SMPPropertyEnum.PASSWORD_POLICY_REGULAR_EXPRESSION.getDefValue());
    }

    @Test
    void everyGeneratedPasswordSatisfiesTheShippedPasswordPolicy() {
        Pattern policy = shippedPasswordPolicy();

        for (int generation = 0; generation < SAMPLE; generation++) {
            String password = HarmonyPasswordGenerator.generate();
            assertTrue(policy.matcher(password).matches(),
                    "generated password does not satisfy the shipped password policy: " + password);
        }
    }

    /**
     * The user policy accepts a valid length without demanding the generator's class floors.
     * A lowercase-only password needs no uppercase letter, digit or symbol.
     */
    @Test
    void theShippedPolicyAcceptsALowercaseOnlyPasswordOfValidLength() {
        assertTrue(shippedPasswordPolicy().matcher("abcdefghijklmnop").matches(),
                "a valid-length password needs no mandatory character composition");
    }

    @Test
    void everyGeneratedPasswordCarriesTheFourClassFloorsInsideTheDeclaredLength() {
        for (int generation = 0; generation < SAMPLE; generation++) {
            String password = HarmonyPasswordGenerator.generate();
            assertEquals(24, password.length());
            assertTrue(password.chars().anyMatch(Character::isDigit), "no digit: " + password);
            assertTrue(password.chars().anyMatch(Character::isLowerCase), "no lowercase: " + password);
            assertTrue(password.chars().anyMatch(Character::isUpperCase), "no uppercase: " + password);
            assertTrue(password.chars().anyMatch(character -> !Character.isLetterOrDigit(character)),
                    "no special character: " + password);
        }
    }

    /**
     * The mechanism exclusions are NUL and line terminators, absent by construction with all
     * whitespace.
     */
    @Test
    void noGeneratedPasswordCarriesWhitespaceOrControlCharacters() {
        for (int generation = 0; generation < SAMPLE; generation++) {
            String password = HarmonyPasswordGenerator.generate();
            assertTrue(password.chars().noneMatch(Character::isWhitespace),
                    "generated password carries whitespace: " + password);
            assertTrue(password.chars().noneMatch(Character::isISOControl),
                    "generated password carries a control character: " + password);
        }
    }

    @Test
    void generatedPasswordsAreDistinctAndCoverTheWholeAlphabet() {
        Set<String> generated = new HashSet<>();
        Set<Character> characters = new HashSet<>();

        for (int generation = 0; generation < SAMPLE; generation++) {
            String password = HarmonyPasswordGenerator.generate();
            generated.add(password);
            password.chars().forEach(character -> characters.add((char) character));
        }

        assertEquals(SAMPLE, generated.size(), "generated passwords repeat");
        // 62 letters and digits plus the thirty-two special characters of the unrestricted set
        assertEquals(94, characters.size(), "the generated alphabet is not the declared one");
    }

    /**
     * The floors hold no fixed position, or the first characters of every password would be
     * guessable.
     */
    @Test
    void theCharacterSatisfyingEachFloorHoldsNoFixedPosition() {
        Set<Integer> digitPositions = new HashSet<>();

        for (int generation = 0; generation < SAMPLE; generation++) {
            String password = HarmonyPasswordGenerator.generate();
            for (int position = 0; position < password.length(); position++) {
                if (Character.isDigit(password.charAt(position))) {
                    digitPositions.add(position);
                }
            }
        }

        assertEquals(24, digitPositions.size(), "a digit never appears at some position");
    }
}
