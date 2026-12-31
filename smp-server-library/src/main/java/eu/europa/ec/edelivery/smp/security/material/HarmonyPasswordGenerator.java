package eu.europa.ec.edelivery.smp.security.material;

import java.security.SecureRandom;

/**
 * Generates passwords for TLS stores and the first administrator: twenty-four characters with at
 * least one digit, one lowercase letter, one uppercase letter and one special character, shuffled
 * so the characters satisfying each floor hold no fixed position.
 *
 * <p>What the platform supports and what it generates are different sets, and this class is only
 * the second. A password an operator brings is supported whatever its characters, NUL and the line
 * terminators of the password-file medium excepted, because those are the only mechanisms that
 * exclude anything. This generator draws from every printable ASCII character except the space,
 * within the repertoire accepted for newly created store material. Nothing is left out for the
 * comfort of a transport: a transport that cannot carry a character is a defect of the transport.
 */
public final class HarmonyPasswordGenerator {

    private static final String DIGITS = "0123456789";

    private static final String LOWERCASE = "abcdefghijklmnopqrstuvwxyz";

    private static final String UPPERCASE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    /** The printable ASCII characters other than letters, digits and the space. */
    private static final String SPECIAL = "~`!@#$%^&+=_<>.,?:;*/{}()[]|'\"\\-";

    private static final String[] REQUIRED_CLASSES = {DIGITS, LOWERCASE, UPPERCASE, SPECIAL};

    private static final String ALPHABET = DIGITS + LOWERCASE + UPPERCASE + SPECIAL;

    private static final int LENGTH = 24;

    private static final SecureRandom RANDOM = new SecureRandom();

    private HarmonyPasswordGenerator() {
    }

    public static String generate() {
        char[] password = new char[LENGTH];
        int position = 0;
        for (String required : REQUIRED_CLASSES) {
            password[position++] = anyOf(required);
        }
        while (position < LENGTH) {
            password[position++] = anyOf(ALPHABET);
        }
        shuffle(password);
        return new String(password);
    }

    private static char anyOf(String characters) {
        return characters.charAt(RANDOM.nextInt(characters.length()));
    }

    /** So the characters satisfying each floor hold no fixed position. */
    private static void shuffle(char[] password) {
        for (int index = password.length - 1; index > 0; index--) {
            int swapWith = RANDOM.nextInt(index + 1);
            char held = password[index];
            password[index] = password[swapWith];
            password[swapWith] = held;
        }
    }
}
