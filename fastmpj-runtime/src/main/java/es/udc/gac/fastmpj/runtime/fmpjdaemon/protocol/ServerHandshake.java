package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * The daemon side of the handshake. {@link #perform} reads the first message of the client, answers with the nonce and
 * the proof of the daemon, and reads the proof of the client, which is the next 32 bytes: whatever follows is the first
 * frame and stays in the reader. When the client does not follow the protocol it answers with the refusal that fits and
 * throws a {@link ProtocolException} with the same message, for the log: the answer does not tell which of the two
 * secrets was wrong.
 */
public final class ServerHandshake
{
    private final byte[] secret;
    private final String productVersion;
    private final Supplier<byte[]> nonces;

    /** @param productVersion the release of FastMPJ, for the message that a client of another version gets */
    public ServerHandshake(byte[] secret, String productVersion)
    {
        this(secret, productVersion, Crypto::nonce);
    }

    ServerHandshake(byte[] secret, String productVersion, Supplier<byte[]> nonces)
    {
        this.secret = secret;
        this.productVersion = productVersion;
        this.nonces = nonces;
    }

    public void perform(FrameReader in, FrameWriter out) throws IOException
    {
        boolean helloSent = false;

        try
        {
            // The magic is judged as soon as it is read: a client that is not one may never send the rest of a hello
            if(!Arrays.equals(in.readBytes(Protocol.CLIENT_MAGIC.length), Protocol.CLIENT_MAGIC))
                throw refused(out, ErrorCode.MALFORMED, "the connection does not start with the magic of a FastMPJ client");

            int version = in.readUnsignedShort();

            if(version != Protocol.VERSION)
                throw refused(out, ErrorCode.VERSION, "protocol version mismatch: this daemon (FastMPJ " + productVersion + ") speaks version "
                        + Protocol.VERSION + ", the client speaks version " + version);

            byte[] nonceClient = in.readBytes(Protocol.NONCE_LENGTH);
            byte[] nonceDaemon = nonces.get();

            out.writeRaw(Protocol.DAEMON_MAGIC);
            out.writeShort(Protocol.VERSION);
            out.writeByte(0);
            out.writeRaw(nonceDaemon);
            out.writeRaw(Crypto.hmac(secret, Protocol.DAEMON_MAGIC, nonceClient, nonceDaemon));
            out.flush();
            helloSent = true;

            byte[] proof = in.readBytes(Protocol.PROOF_LENGTH);

            if(!MessageDigest.isEqual(proof, Crypto.hmac(secret, Protocol.CLIENT_MAGIC, nonceDaemon, nonceClient)))
            {
                out.error(ErrorCode.AUTH, "authentication failed");
                out.flush();
                throw new ProtocolException(ErrorCode.AUTH, "the client did not prove that it knows the secret");
            }
        }
        catch(SocketTimeoutException e)
        {
            // What the refusal looks like depends on whether the daemon has already spoken: after its hello, errors are frames
            String message = helloSent ? "timed out waiting for the proof of the client" : "timed out waiting for the first message of the client";

            try
            {
                if(helloSent)
                {
                    out.error(ErrorCode.TIMEOUT, message);
                    out.flush();
                }
                else
                    refuse(out, ErrorCode.TIMEOUT, message);
            }
            catch(IOException ignored)
            {
                // the client has gone too: there is nobody to tell
            }

            throw new ProtocolException(ErrorCode.TIMEOUT, message);
        }
    }

    /** Refuses a client that has not started a handshake, because of a limit of the daemon, for instance. */
    public static void refuse(FrameWriter out, ErrorCode code, String message) throws IOException
    {
        out.writeRaw(Protocol.DAEMON_MAGIC);
        out.writeShort(Protocol.VERSION);
        out.writeByte(1);
        out.writeByte(code.code());
        out.writeString16(message);
        out.flush();
    }

    private static ProtocolException refused(FrameWriter out, ErrorCode code, String message) throws IOException
    {
        refuse(out, code, message);
        return new ProtocolException(code, message);
    }
}
