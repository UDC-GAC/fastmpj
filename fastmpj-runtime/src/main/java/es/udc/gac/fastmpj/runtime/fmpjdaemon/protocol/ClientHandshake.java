package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.Supplier;

/**
 * The client side of the handshake, in two steps so that the proof of the client goes in the packet of the first frame,
 * with no round trip of its own: {@link #hello} sends the first message and flushes; {@link #complete} reads the answer
 * of the daemon, checks that the daemon knows the secret, and writes the proof of the client <em>without flushing it</em>.
 * Nothing is sent to a daemon that has not proved itself: that is what keeps the command line and the environment of a job
 * from reaching a program that is not the daemon of the user.
 */
public final class ClientHandshake
{
    /** The first four bytes of a stream of Java serialization (the magic and the version of ObjectOutputStream). */
    private static final byte[] JAVA_SERIALIZATION_HEADER = {(byte) 0xAC, (byte) 0xED, 0x00, 0x05};

    private final byte[] secret;
    private final Supplier<byte[]> nonces;
    private byte[] nonce;

    public ClientHandshake(byte[] secret)
    {
        this(secret, Crypto::nonce);
    }

    ClientHandshake(byte[] secret, Supplier<byte[]> nonces)
    {
        this.secret = secret;
        this.nonces = nonces;
    }

    public void hello(FrameWriter out) throws IOException
    {
        nonce = nonces.get();

        out.writeRaw(Protocol.CLIENT_MAGIC);
        out.writeShort(Protocol.VERSION);
        out.writeRaw(nonce);
        out.flush();
    }

    /**
     * @throws RefusedException  the daemon refused (too many connections, another version...)
     * @throws ProtocolException what answered is not a daemon, or it does not know the secret
     * @throws java.io.EOFException the connection ended
     */
    public void complete(FrameReader in, FrameWriter out) throws IOException
    {
        byte[] magic = in.readBytes(Protocol.DAEMON_MAGIC.length);

        if(Arrays.equals(magic, Protocol.CLIENT_MAGIC))
            throw new ProtocolException(ErrorCode.MALFORMED, "the answer is the first message of this client: the connection was made to itself, "
                    + "there is no FastMPJ daemon at that address");

        // A daemon of 1.0_7 reads Java objects: it answers with the header of an ObjectOutputStream, and stops itself when it cannot read what it gets
        if(Arrays.equals(magic, JAVA_SERIALIZATION_HEADER))
            throw new ProtocolException(ErrorCode.VERSION, "what answered is a daemon of FastMPJ 1.0_7 (or another program that speaks Java serialization): "
                    + "the daemons of 1.0_7 do not speak the protocol of this version and stopped when they got this connection; start the daemons of this version on every node");

        if(!Arrays.equals(magic, Protocol.DAEMON_MAGIC))
            throw new ProtocolException(ErrorCode.MALFORMED, "not a FastMPJ daemon: the answer does not start with its magic");

        int version = in.readUnsignedShort();
        int kind = in.readUnsignedByte();

        if(kind == 1)
        {
            int code = in.readUnsignedByte();
            throw new RefusedException(code, in.readString16());
        }

        if(kind != 0)
            throw new ProtocolException(ErrorCode.MALFORMED, "not a FastMPJ daemon: unknown kind of answer " + kind);

        if(version != Protocol.VERSION)
            throw new ProtocolException(ErrorCode.VERSION, "the daemon speaks version " + version + " of the protocol and this client version " + Protocol.VERSION);

        byte[] nonceDaemon = in.readBytes(Protocol.NONCE_LENGTH);
        byte[] proof = in.readBytes(Protocol.PROOF_LENGTH);

        if(!MessageDigest.isEqual(proof, Crypto.hmac(secret, Protocol.DAEMON_MAGIC, nonce, nonceDaemon)))
            throw new ProtocolException(ErrorCode.AUTH, "the daemon did not prove that it knows the secret: check that the secret file is the same on both machines");

        out.writeRaw(Crypto.hmac(secret, Protocol.CLIENT_MAGIC, nonceDaemon, nonce));
    }
}
