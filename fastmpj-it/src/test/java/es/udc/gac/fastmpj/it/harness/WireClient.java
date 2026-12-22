package es.udc.gac.fastmpj.it.harness;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * A client of the protocol of the daemons that is written from its specification (the
 * documentation of the protocol), not from the runtime: it is the independent implementation that the real daemon is
 * checked against. It speaks raw bytes so that tests can also send what a correct client never would.
 *
 * <p>Whatever the daemon does wrong (it closes the connection, it does not answer, it answers something else) makes
 * the method fail the test with an assertion, which is what {@code @KnownFailure} expects of a known problem.
 *
 * <p>All numbers are big-endian. The handshake is {@code "FMPC" u16:version nonce[16]} from the client, then
 * {@code "FMPD" u16:version u8:kind}, kind 0 followed by {@code nonce[16] proof[32]} and kind 1 by an error body, and
 * {@code proof[32]} from the client, followed at once by its first frame. Frames are {@code u8:type u32:length payload}.
 */
public final class WireClient implements AutoCloseable
{
    public static final int PROTOCOL_VERSION = 1;
    public static final int MAX_PAYLOAD = 1 << 20;
    public static final int NONCE_LENGTH = 16;
    public static final int PROOF_LENGTH = 32;

    public static final byte[] CLIENT_MAGIC = "FMPC".getBytes(StandardCharsets.US_ASCII);
    public static final byte[] DAEMON_MAGIC = "FMPD".getBytes(StandardCharsets.US_ASCII);

    /** Types of frame sent by the client. */
    public static final int START_JOB = 1, CANCEL_JOB = 2, KILL = 3, PING = 4, STOP = 5, LIST_JOBS = 6, HEARTBEAT = 7;

    /** Types of frame sent by the daemon ({@link #HEARTBEAT} is the same in both directions). */
    public static final int JOB_ACCEPTED = 0x81, RANK_OUTPUT = 0x82, RANK_EXITED = 0x83, JOB_FINISHED = 0x84, ERROR = 0x85, PONG = 0x86,
            JOBS = 0x87, DONE = 0x88;

    /** Codes of an error. */
    public static final int AUTH = 1, VERSION = 2, BUSY = 3, MALFORMED = 4, TOO_LARGE = 5, UNSUPPORTED = 6, TIMEOUT = 7;

    public static final class Frame
    {
        private final int type;
        private final byte[] payload;

        public Frame(int type, byte[] payload)
        {
            this.type = type;
            this.payload = payload;
        }

        public int type()
        {
            return type;
        }

        public byte[] payload()
        {
            return payload;
        }
    }

    public static final class Error
    {
        private final int code;
        private final String message;

        public Error(int code, String message)
        {
            this.code = code;
            this.message = message;
        }

        public int code()
        {
            return code;
        }

        public String message()
        {
            return message;
        }
    }

    /** What the daemon answers to the first message: either its nonce and its proof, or an error. */
    public static final class ServerHello
    {
        private final int version;
        private final byte[] nonce;
        private final byte[] proof;
        private final Error error;

        public ServerHello(int version, byte[] nonce, byte[] proof, Error error)
        {
            this.version = version;
            this.nonce = nonce;
            this.proof = proof;
            this.error = error;
        }

        public int version()
        {
            return version;
        }

        public byte[] nonce()
        {
            return nonce;
        }

        public byte[] proof()
        {
            return proof;
        }

        public Error error()
        {
            return error;
        }
    }

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private byte[] nonce;

    private WireClient(Socket socket) throws IOException
    {
        this.socket = socket;
        this.in = new DataInputStream(socket.getInputStream());
        this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    /** Opens a connection; a read that takes longer than the timeout fails the test. */
    public static WireClient connect(String host, int port, Duration timeout)
    {
        try
        {
            Socket socket = new Socket();
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout((int) timeout.toMillis());
            return new WireClient(socket);
        }
        catch(IOException e)
        {
            fail("cannot connect to " + host + ":" + port + ": " + e);
            return null;
        }
    }

    /** Connects and completes the handshake, checking the proof of the daemon: the connection is ready for commands. */
    public static WireClient open(String host, int port, byte[] key, Duration timeout)
    {
        WireClient client = connect(host, port, timeout);

        try
        {
            client.sendHello(PROTOCOL_VERSION);
            ServerHello hello = client.readServerHello();

            if(hello.error() != null)
                fail("the daemon refused the handshake: " + hello.error());

            client.checkDaemonProof(key, hello);
            client.sendProof(key, hello);
            return client;
        }
        catch(Throwable t)
        {
            client.close();
            throw t;
        }
    }

    /** Sends the first message with the version and a new random nonce. */
    public void sendHello(int version)
    {
        sendHello(version, new byte[NONCE_LENGTH]);
    }

    /** Sends the first message; the nonce is random unless the caller passes its own (a zero array means random). */
    public void sendHello(int version, byte[] chosenNonce)
    {
        nonce = chosenNonce.clone();

        if(isZero(nonce))
            new SecureRandom().nextBytes(nonce);

        try
        {
            out.write(CLIENT_MAGIC);
            out.writeShort(version);
            out.write(nonce);
            out.flush();
        }
        catch(IOException e)
        {
            fail("cannot send the first message: " + e);
        }
    }

    public ServerHello readServerHello()
    {
        byte[] magic = readBytes(4, "the magic of the daemon");

        if(!java.util.Arrays.equals(magic, DAEMON_MAGIC))
            fail("the answer does not start with the magic FMPD but with " + Hex.format(magic));

        int version = readUnsignedShort("the version of the daemon");
        int kind = readUnsignedByte("the kind of the answer");

        if(kind == 0)
            return new ServerHello(version, readBytes(NONCE_LENGTH, "the nonce of the daemon"), readBytes(PROOF_LENGTH, "the proof of the daemon"), null);

        if(kind == 1)
            return new ServerHello(version, null, null, readErrorBody());

        fail("unknown kind of answer " + kind);
        return null;
    }

    /** Fails unless the daemon proved that it knows the secret: {@code HMAC(secret, "FMPD" | nonce of the client | nonce of the daemon)}. */
    public void checkDaemonProof(byte[] key, ServerHello hello)
    {
        byte[] expected = Secrets.hmac(key, DAEMON_MAGIC, nonce, hello.nonce());

        if(!java.security.MessageDigest.isEqual(expected, hello.proof()))
            fail("the proof of the daemon does not match the secret");
    }

    /** Writes the proof of the client without flushing it: the first frame goes in the same packet. */
    public void sendProof(byte[] key, ServerHello hello)
    {
        byte[] proof = Secrets.hmac(key, CLIENT_MAGIC, hello.nonce(), nonce);

        try
        {
            out.write(proof);
        }
        catch(IOException e)
        {
            fail("cannot send the proof: " + e);
        }
    }

    /** Sends a frame and flushes (together with the proof, if it has not been sent yet). */
    public void send(int type, byte[] payload)
    {
        try
        {
            out.writeByte(type);
            out.writeInt(payload.length);
            out.write(payload);
            out.flush();
        }
        catch(IOException e)
        {
            fail("cannot send a frame of type " + type + ": " + e);
        }
    }

    /** Sends only the header of a frame, which claims a payload of that length that is never sent. */
    public void sendHeader(int type, long length)
    {
        try
        {
            out.writeByte(type);
            out.writeInt((int) length);
            out.flush();
        }
        catch(IOException e)
        {
            fail("cannot send the header of a frame: " + e);
        }
    }

    public void sendRaw(byte[] bytes)
    {
        try
        {
            out.write(bytes);
            out.flush();
        }
        catch(IOException e)
        {
            fail("cannot send bytes: " + e);
        }
    }

    public Frame readFrame()
    {
        int type = readUnsignedByte("the type of a frame");
        int length = readInt("the length of a frame");

        if(length < 0 || length > MAX_PAYLOAD)
            fail("the daemon sent a frame of type " + type + " with an invalid length " + length);

        return new Frame(type, readBytes(length, "the payload of a frame of type " + type));
    }

    /** Reads a frame, which has to be of that type; heartbeats in between are not frames of the conversation and are skipped. */
    public Frame readFrame(int expectedType)
    {
        Frame frame = readFrame();

        while(frame.type() == HEARTBEAT && expectedType != HEARTBEAT)
            frame = readFrame();

        if(frame.type() != expectedType)
            fail("expected a frame of type " + expectedType + " but got " + frame.type()
                    + (frame.type() == ERROR ? ": " + parseError(frame) : ""));

        return frame;
    }

    /** Reads a frame that has to be an error. */
    public Error readError()
    {
        return parseError(readFrame(ERROR));
    }

    public static Error parseError(Frame frame)
    {
        try
        {
            DataInputStream body = new DataInputStream(new java.io.ByteArrayInputStream(frame.payload()));
            int code = body.readUnsignedByte();
            byte[] text = new byte[body.readUnsignedShort()];
            body.readFully(text);
            return new Error(code, new String(text, StandardCharsets.UTF_8));
        }
        catch(IOException e)
        {
            fail("an error frame is malformed: " + e);
            return null;
        }
    }

    /**
     * True if the daemon closes the connection (end of stream or reset) within the time, ignoring what it still sends;
     * false if it is still open then.
     */
    public boolean closedByPeer(Duration within)
    {
        try
        {
            socket.setSoTimeout((int) within.toMillis());
            byte[] sink = new byte[4096];

            while(true)
            {
                if(in.read(sink) < 0)
                    return true;
            }
        }
        catch(SocketTimeoutException e)
        {
            return false;
        }
        catch(SocketException e)
        {
            return true;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close()
    {
        try
        {
            socket.close();
        }
        catch(IOException e)
        {
            // nothing to do: the test is over with this connection
        }
    }

    public static byte[] u64(long value)
    {
        return java.nio.ByteBuffer.allocate(8).putLong(value).array();
    }

    private Error readErrorBody()
    {
        int code = readUnsignedByte("the code of an error");
        byte[] text = readBytes(readUnsignedShort("the length of the message of an error"), "the message of an error");
        return new Error(code, new String(text, StandardCharsets.UTF_8));
    }

    private byte[] readBytes(int count, String what)
    {
        byte[] bytes = new byte[count];

        try
        {
            in.readFully(bytes);
            return bytes;
        }
        catch(SocketTimeoutException e)
        {
            fail("timed out waiting for " + what);
        }
        catch(EOFException e)
        {
            fail("the daemon closed the connection while the test waited for " + what);
        }
        catch(SocketException e)
        {
            fail("the connection failed while the test waited for " + what + ": " + e.getMessage());
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }

        return bytes;
    }

    private int readUnsignedByte(String what)
    {
        return readBytes(1, what)[0] & 0xFF;
    }

    private int readUnsignedShort(String what)
    {
        byte[] b = readBytes(2, what);
        return ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
    }

    private int readInt(String what)
    {
        return java.nio.ByteBuffer.wrap(readBytes(4, what)).getInt();
    }

    private static boolean isZero(byte[] bytes)
    {
        for(byte b : bytes)
        {
            if(b != 0)
                return false;
        }

        return true;
    }
}
