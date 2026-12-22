package es.udc.gac.fastmpj.it.harness;

/**
 * Lowercase hexadecimal text, in place of {@code java.util.HexFormat}, which needs Java 17.
 */
public final class Hex
{
    private static final char[] DIGITS = "0123456789abcdef".toCharArray();

    private Hex()
    {}

    public static String format(byte[] bytes)
    {
        char[] text = new char[bytes.length * 2];

        for(int i = 0; i < bytes.length; i++)
        {
            text[2 * i] = DIGITS[(bytes[i] >> 4) & 0xF];
            text[2 * i + 1] = DIGITS[bytes[i] & 0xF];
        }

        return new String(text);
    }

    public static byte[] parse(String text)
    {
        if(text.length() % 2 != 0)
            throw new IllegalArgumentException("odd number of hexadecimal digits: " + text.length());

        byte[] bytes = new byte[text.length() / 2];

        for(int i = 0; i < bytes.length; i++)
        {
            int high = Character.digit(text.charAt(2 * i), 16), low = Character.digit(text.charAt(2 * i + 1), 16);

            if(high < 0 || low < 0)
                throw new IllegalArgumentException("not a hexadecimal digit at " + 2 * i + " of " + text);

            bytes[i] = (byte) (high << 4 | low);
        }

        return bytes;
    }
}
