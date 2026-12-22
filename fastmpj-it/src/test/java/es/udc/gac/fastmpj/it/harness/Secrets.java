package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The shared secret of the daemons and its use, written from the specification of the protocol and not from the
 * runtime: the tests check the runtime against it. The file holds the 32 bytes of the key in hexadecimal.
 */
public final class Secrets
{
    public static final int LENGTH = 32;

    private Secrets()
    {}

    /** Writes a new random secret with permissions 0600 and returns the key. */
    public static byte[] create(Path file)
    {
        byte[] key = new byte[LENGTH];
        new SecureRandom().nextBytes(key);
        write(file, key);
        return key;
    }

    public static void write(Path file, byte[] key)
    {
        try
        {
            Files.deleteIfExists(file);
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Files.writeString(file, Hex.format(key) + "\n", StandardCharsets.US_ASCII);
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] read(Path file)
    {
        try
        {
            return Hex.parse(Files.readString(file, StandardCharsets.US_ASCII).strip());
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /** HMAC-SHA256 of the concatenation of the parts. */
    public static byte[] hmac(byte[] key, byte[]... parts)
    {
        try
        {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));

            for(byte[] part : parts)
                mac.update(part);

            return mac.doFinal();
        }
        catch(GeneralSecurityException e)
        {
            throw new IllegalStateException(e);
        }
    }
}
