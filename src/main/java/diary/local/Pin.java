package diary.local;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class Pin {
    static boolean matches(String input, String expected) {
        if (!input.matches("[0-9]{4}")) return false;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder actual = new StringBuilder("sha256_");
            for (byte b : hash) {
                actual.append(Character.forDigit((b & 255) >>> 4, 16));
                actual.append(Character.forDigit(b & 15, 16));
            }
            return MessageDigest.isEqual(actual.toString().getBytes(StandardCharsets.UTF_8),
                    expected.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
