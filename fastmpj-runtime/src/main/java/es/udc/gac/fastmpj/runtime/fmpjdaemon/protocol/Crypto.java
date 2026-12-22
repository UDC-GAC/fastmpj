package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** The two primitives of the handshake. */
final class Crypto
{
    private static final String HMAC = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();

    private Crypto()
    {}

    /** HMAC-SHA256 with the key over the concatenation of the parts. */
    static byte[] hmac(byte[] key, byte[]... parts)
    {
        try
        {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));

            for(byte[] part : parts)
                mac.update(part);

            return mac.doFinal();
        }
        catch(GeneralSecurityException e)
        {
            // HmacSHA256 is in every Java platform, and the key has no restrictions
            throw new IllegalStateException(e);
        }
    }

    static byte[] nonce()
    {
        byte[] nonce = new byte[Protocol.NONCE_LENGTH];
        RANDOM.nextBytes(nonce);
        return nonce;
    }
}
