package diary.local;

public class PinTest {
    public static void main(String[] args) {
        String digest = System.getenv("TEST_DIGEST");
        String expected = System.getenv("TEST_PIN");
        assert Pin.matches(expected, digest);
        assert !Pin.matches("", digest);
        assert !Pin.matches(expected.substring(1), digest);
        assert !Pin.matches(expected + "0", digest);
        assert !Pin.matches("abcd", digest);
        for (int i = 0; i < 10000; i++) {
            String input = Integer.toString(10000 + i).substring(1);
            assert Pin.matches(input, digest) == input.equals(expected);
        }
        System.out.println("PIN tests passed");
    }
}
