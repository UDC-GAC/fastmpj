package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The handshake: the client sends {@code "FMPC" version nonce}, the daemon answers {@code "FMPD" version 0
 * nonce proof} (or {@code "FMPD" version 1 code message}), and the client closes with its own proof, which the first frame
 * follows without waiting. Each proof is an HMAC-SHA256 of the secret over the magic of its sender and the two nonces.
 * The bytes are checked against an HMAC computed here, not with the code under test.
 */
class HandshakeTest
{
    private static final String PRODUCT = "2.0.0-test";

    private byte[] secret;

    @BeforeEach
    void secret()
    {
        secret = new byte[Protocol.SECRET_LENGTH];
        new SecureRandom().nextBytes(secret);
    }

    private static byte[] hmac(byte[] key, byte[]... parts)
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

    private static byte[] concat(byte[]... parts)
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        for(byte[] part : parts)
            out.write(part, 0, part.length);

        return out.toByteArray();
    }

    private static byte[] bytes(int... values)
    {
        byte[] result = new byte[values.length];

        for(int i = 0; i < values.length; i++)
            result[i] = (byte) values[i];

        return result;
    }

    /** What the client writes in its first message. */
    private static byte[] clientHello(int version, byte[] nonce)
    {
        return concat(Protocol.CLIENT_MAGIC, bytes(version >> 8, version & 0xFF), nonce);
    }

    private byte[] serverHello(int version, byte[] nonceClient, byte[] nonceDaemon)
    {
        return concat(Protocol.DAEMON_MAGIC, bytes(version >> 8, version & 0xFF, 0), nonceDaemon,
                hmac(secret, Protocol.DAEMON_MAGIC, nonceClient, nonceDaemon));
    }

    private static byte[] filled(int value)
    {
        byte[] nonce = new byte[Protocol.NONCE_LENGTH];
        Arrays.fill(nonce, (byte) value);
        return nonce;
    }

    // ---- The client

    @Test
    void theClientStartsWithItsMagicTheVersionAndANonce() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        new ClientHandshake(secret).hello(new FrameWriter(wire));

        byte[] sent = wire.toByteArray();
        assertEquals(4 + 2 + Protocol.NONCE_LENGTH, sent.length);
        assertArrayEquals(Protocol.CLIENT_MAGIC, Arrays.copyOfRange(sent, 0, 4));
        assertEquals(0, sent[4]);
        assertEquals(Protocol.VERSION, sent[5]);
    }

    @Test
    void theClientHelloIsFlushedBecauseTheDaemonAnswersToIt() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        new ClientHandshake(secret).hello(new FrameWriter(wire));

        assertEquals(22, wire.size());
    }

    @Test
    void everyHandshakeUsesANewNonce() throws IOException
    {
        Set<String> nonces = new HashSet<>();

        for(int i = 0; i < 50; i++)
        {
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            new ClientHandshake(secret).hello(new FrameWriter(wire));
            nonces.add(Arrays.toString(Arrays.copyOfRange(wire.toByteArray(), 6, 22)));
        }

        assertEquals(50, nonces.size(), "a nonce was repeated");
    }

    @Test
    void theClientAnswersTheProofOfTheDaemonWithItsOwnWithoutFlushingIt() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        FrameWriter out = new FrameWriter(wire);
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(out);
        byte[] nonceClient = Arrays.copyOfRange(wire.toByteArray(), 6, 22);
        wire.reset();

        client.complete(new FrameReader(new ByteArrayInputStream(serverHello(Protocol.VERSION, nonceClient, filled(7)))), out);

        assertEquals(0, wire.size(), "the proof has to travel in the packet of the first frame");

        out.send(FrameType.PING);
        out.flush();

        byte[] expected = concat(hmac(secret, Protocol.CLIENT_MAGIC, filled(7), nonceClient), bytes(4, 0, 0, 0, 0));
        assertArrayEquals(expected, wire.toByteArray());
    }

    @Test
    void theClientDoesNotSendItsProofToADaemonThatProvesNothing() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        FrameWriter out = new FrameWriter(wire);
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(out);
        byte[] nonceClient = Arrays.copyOfRange(wire.toByteArray(), 6, 22);
        wire.reset();

        // A daemon that does not know the secret signs with another one
        byte[] other = new byte[Protocol.SECRET_LENGTH];
        byte[] hello = concat(Protocol.DAEMON_MAGIC, bytes(0, Protocol.VERSION, 0), filled(7), hmac(other, Protocol.DAEMON_MAGIC, nonceClient, filled(7)));

        ProtocolException e = assertThrows(ProtocolException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(hello)), out));

        assertEquals(ErrorCode.AUTH, e.code());
        assertTrue(e.getMessage().contains("secret"), e.getMessage());
        out.flush();
        assertEquals(0, wire.size(), "nothing may follow the hello: the daemon that cannot prove itself must not get the job");
    }

    @Test
    void aProofThatBelongsToAnotherNonceOfTheClientIsNotAccepted() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        FrameWriter out = new FrameWriter(wire);
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(out);

        // A recorded answer to a previous connection: right secret, other client nonce
        byte[] replayed = serverHello(Protocol.VERSION, filled(1), filled(7));

        assertEquals(ErrorCode.AUTH, assertThrows(ProtocolException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(replayed)), out)).code());
    }

    @Test
    void theClientRecognizesItsOwnHelloComingBack() throws IOException
    {
        // TCP can connect a socket to itself: then the client reads what it wrote
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(wire));

        ProtocolException e = assertThrows(ProtocolException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(wire.toByteArray())), new FrameWriter(new ByteArrayOutputStream())));

        assertTrue(e.getMessage().contains("itself"), e.getMessage());
    }

    @Test
    void theClientDoesNotTakeAnythingElseForADaemon() throws IOException
    {
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(new ByteArrayOutputStream()));

        ProtocolException e = assertThrows(ProtocolException.class, () -> client.complete(
                new FrameReader(new ByteArrayInputStream("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII))), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.MALFORMED, e.code());
        assertTrue(e.getMessage().contains("not a FastMPJ daemon"), e.getMessage());
    }

    @Test
    void theClientRecognizesADaemonOfFastMpj107ByTheHeaderOfJavaSerialization() throws IOException
    {
        // What a daemon of 1.0_7 sends to a client that it does not understand: the header of an ObjectOutputStream
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(new ByteArrayOutputStream()));
        byte[] header = {(byte) 0xAC, (byte) 0xED, 0x00, 0x05};

        ProtocolException e = assertThrows(ProtocolException.class,
                () -> client.complete(new FrameReader(new ByteArrayInputStream(header)), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.VERSION, e.code());
        assertTrue(e.getMessage().contains("1.0_7"), e.getMessage());
        assertTrue(e.getMessage().contains("stopped"), e.getMessage());
    }

    @Test
    void theClientReportsTheRefusalOfTheDaemonWithItsMessage() throws IOException
    {
        ByteArrayOutputStream refusal = new ByteArrayOutputStream();
        ServerHandshake.refuse(new FrameWriter(refusal), ErrorCode.BUSY, "too many connections");
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(new ByteArrayOutputStream()));

        RefusedException e = assertThrows(RefusedException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(refusal.toByteArray())), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.BUSY, e.code());
        assertEquals("too many connections", e.getMessage());
    }

    @Test
    void aDaemonThatClosesDuringTheHandshakeIsAnEndOfStream() throws IOException
    {
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(new ByteArrayOutputStream()));

        assertThrows(EOFException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(new byte[0])), new FrameWriter(new ByteArrayOutputStream())));
        assertThrows(EOFException.class, () -> client.complete(new FrameReader(new ByteArrayInputStream(Protocol.DAEMON_MAGIC)), new FrameWriter(new ByteArrayOutputStream())));
    }

    // ---- The daemon

    private static byte[] input(byte[]... parts)
    {
        return concat(parts);
    }

    private ServerHandshake server(byte[] nonceDaemon)
    {
        return new ServerHandshake(secret, PRODUCT, () -> nonceDaemon.clone());
    }

    @Test
    void theDaemonAnswersWithItsNonceAndItsProof() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        byte[] proof = hmac(secret, Protocol.CLIENT_MAGIC, filled(9), filled(3));

        server(filled(9)).perform(new FrameReader(new ByteArrayInputStream(input(clientHello(Protocol.VERSION, filled(3)), proof))), new FrameWriter(wire));

        assertArrayEquals(serverHello(Protocol.VERSION, filled(3), filled(9)), wire.toByteArray());
    }

    @Test
    void theDaemonLeavesTheBytesAfterTheProofForTheFrames() throws IOException
    {
        byte[] proof = hmac(secret, Protocol.CLIENT_MAGIC, filled(9), filled(3));
        FrameReader in = new FrameReader(new ByteArrayInputStream(input(clientHello(Protocol.VERSION, filled(3)), proof, bytes(4, 0, 0, 0, 0))));

        server(filled(9)).perform(in, new FrameWriter(new ByteArrayOutputStream()));

        assertEquals(FrameType.PING, in.next(), "the first frame comes in the same packet as the proof and has to be read after it");
    }

    @Test
    void theDaemonRefusesAProofMadeWithAnotherSecretWithAnErrorFrameAndFails() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        byte[] other = new byte[Protocol.SECRET_LENGTH];
        byte[] proof = hmac(other, Protocol.CLIENT_MAGIC, filled(9), filled(3));

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream(input(clientHello(Protocol.VERSION, filled(3)), proof))), new FrameWriter(wire)));

        assertEquals(ErrorCode.AUTH, e.code());

        // After its hello the daemon talks in frames: the refusal is an error frame, that the client reads like any other
        byte[] sent = wire.toByteArray();
        FrameReader answer = new FrameReader(new ByteArrayInputStream(Arrays.copyOfRange(sent, 55, sent.length)));
        assertEquals(FrameType.ERROR, answer.next());
        assertEquals(ErrorCode.AUTH, answer.refusal().code());
        assertFalse(answer.refusal().getMessage().contains(Arrays.toString(secret)), "the message must not give anything away");
    }

    @Test
    void aProofThatTheClientComputedWithTheNonceOfAnotherConnectionIsRefused() throws IOException
    {
        byte[] replayed = hmac(secret, Protocol.CLIENT_MAGIC, filled(8), filled(3));

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream(input(clientHello(Protocol.VERSION, filled(3)), replayed))), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.AUTH, e.code());
    }

    @Test
    void theProofOfTheDaemonIsNotAcceptedAsTheProofOfTheClient() throws IOException
    {
        // The reflection attack: the labels of the two directions differ so that one proof cannot stand for the other
        byte[] reflected = hmac(secret, Protocol.DAEMON_MAGIC, filled(3), filled(9));

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream(input(clientHello(Protocol.VERSION, filled(3)), reflected))), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.AUTH, e.code());
    }

    @Test
    void aConnectionThatDoesNotStartWithTheMagicOfAClientIsRefusedAtOnce() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        // Five bytes, and then nothing: the daemon cannot wait for the 22 bytes of a hello that is not coming
        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream("GET /".getBytes(StandardCharsets.US_ASCII))), new FrameWriter(wire)));

        assertEquals(ErrorCode.MALFORMED, e.code());
        assertArrayEquals(refusal(ErrorCode.MALFORMED, e.getMessage()), wire.toByteArray());
    }

    @Test
    void theDaemonDoesNotAnswerItsOwnMagicAsIfItWereAClient() throws IOException
    {
        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream(serverHello(Protocol.VERSION, filled(3), filled(9)))), new FrameWriter(new ByteArrayOutputStream())));

        assertEquals(ErrorCode.MALFORMED, e.code());
    }

    @Test
    void aClientOfAnotherVersionIsToldWhichOnesDiffer() throws IOException
    {
        for(int version : new int[] {0, 2, 65535})
        {
            ByteArrayOutputStream wire = new ByteArrayOutputStream();

            ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                    new FrameReader(new ByteArrayInputStream(clientHello(version, filled(3)))), new FrameWriter(wire)));

            assertEquals(ErrorCode.VERSION, e.code());
            assertTrue(e.getMessage().contains("version " + Protocol.VERSION) && e.getMessage().contains("version " + version), e.getMessage());
            assertTrue(e.getMessage().contains(PRODUCT), "the message names the release of the daemon: " + e.getMessage());

            // The refusal says which version the daemon speaks, so that a client of any release can report it
            byte[] sent = wire.toByteArray();
            assertArrayEquals(refusal(ErrorCode.VERSION, e.getMessage()), sent);
            assertEquals(Protocol.VERSION, ((sent[4] & 0xFF) << 8) | (sent[5] & 0xFF));
        }
    }

    @Test
    void aClientThatEndsInTheMiddleOfItsHelloOrItsProofIsAnEndOfStream() throws IOException
    {
        byte[] hello = clientHello(Protocol.VERSION, filled(3));

        assertThrows(EOFException.class, () -> server(filled(9)).perform(new FrameReader(new ByteArrayInputStream(new byte[0])), new FrameWriter(new ByteArrayOutputStream())));
        assertThrows(EOFException.class, () -> server(filled(9)).perform(new FrameReader(new ByteArrayInputStream(Arrays.copyOf(hello, 10))), new FrameWriter(new ByteArrayOutputStream())));
        assertThrows(EOFException.class, () -> server(filled(9)).perform(
                new FrameReader(new ByteArrayInputStream(input(hello, new byte[10]))), new FrameWriter(new ByteArrayOutputStream())));
    }

    @Test
    void theRefusalOfTheHandshakeHasTheFormOfTheSpecification() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        ServerHandshake.refuse(new FrameWriter(wire), ErrorCode.BUSY, "busy");

        assertArrayEquals(bytes('F', 'M', 'P', 'D', 0, Protocol.VERSION, 1, 3, 0, 4, 'b', 'u', 's', 'y'), wire.toByteArray());
    }

    private static byte[] refusal(ErrorCode code, String message)
    {
        byte[] text = message.getBytes(StandardCharsets.UTF_8);
        return concat(Protocol.DAEMON_MAGIC, bytes(0, Protocol.VERSION, 1, code.code(), text.length >> 8, text.length & 0xFF), text);
    }

    // ---- Both ends

    /** Runs the two ends against each other over pipes, as the two ends of a socket. */
    private static class Meeting
    {
        final FrameReader clientIn;
        final FrameWriter clientOut;
        final FrameReader serverIn;
        final FrameWriter serverOut;
        final PipedOutputStream toServer = new PipedOutputStream();
        final PipedOutputStream toClient = new PipedOutputStream();

        Meeting() throws IOException
        {
            serverIn = new FrameReader(new PipedInputStream(toServer, 4096));
            clientIn = new FrameReader(new PipedInputStream(toClient, 4096));
            clientOut = new FrameWriter(toServer);
            serverOut = new FrameWriter(toClient);
        }
    }

    @Test
    void aClientAndADaemonThatShareTheSecretComplete() throws Exception
    {
        Meeting meeting = new Meeting();
        CompletableFuture<Void> daemon = CompletableFuture.runAsync(() ->
        {
            try
            {
                new ServerHandshake(secret, PRODUCT).perform(meeting.serverIn, meeting.serverOut);
                assertEquals(FrameType.PING, meeting.serverIn.next());
                meeting.serverOut.send(FrameType.PONG);
                meeting.serverOut.flush();
            }
            catch(IOException e)
            {
                throw new IllegalStateException(e);
            }
        });

        ClientHandshake client = new ClientHandshake(secret);
        client.hello(meeting.clientOut);
        client.complete(meeting.clientIn, meeting.clientOut);
        meeting.clientOut.send(FrameType.PING);
        meeting.clientOut.flush();

        assertEquals(FrameType.PONG, meeting.clientIn.next());
        daemon.get(10, TimeUnit.SECONDS);
    }

    @Test
    void aClientAndADaemonWithDifferentSecretsDoNotComplete() throws Exception
    {
        Meeting meeting = new Meeting();
        byte[] other = new byte[Protocol.SECRET_LENGTH];
        CompletableFuture<Throwable> daemon = CompletableFuture.supplyAsync(() ->
        {
            try
            {
                new ServerHandshake(other, PRODUCT).perform(meeting.serverIn, meeting.serverOut);
                return null;
            }
            catch(IOException e)
            {
                return e;
            }
        });

        ClientHandshake client = new ClientHandshake(secret);
        client.hello(meeting.clientOut);

        ProtocolException e = assertThrows(ProtocolException.class, () -> client.complete(meeting.clientIn, meeting.clientOut));
        meeting.toServer.close();

        assertEquals(ErrorCode.AUTH, e.code());
        assertNotNull(daemon.get(10, TimeUnit.SECONDS), "the daemon cannot have accepted a client that stopped without a proof");
    }

    // ---- Timeouts: the socket throws SocketTimeoutException when the other end stops

    /** An input that gives the bytes that it has and then times out, as a socket that the other end stopped writing to. */
    private static java.io.InputStream thenTimeout(byte[] data)
    {
        return new java.io.InputStream()
        {
            private int position = 0;

            @Override
            public int read() throws IOException
            {
                if(position < data.length)
                    return data[position++] & 0xFF;

                throw new java.net.SocketTimeoutException("Read timed out");
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException
            {
                if(length == 0)
                    return 0;

                int first = read();
                buffer[offset] = (byte) first;
                return 1;
            }
        };
    }

    @Test
    void aClientThatSaysNothingGetsTheTimeoutAsAHandshakeRefusal() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(new FrameReader(thenTimeout(new byte[0])), new FrameWriter(wire)));

        assertEquals(ErrorCode.TIMEOUT, e.code());
        // No hello of the daemon has been sent yet, so the refusal has the form of the handshake
        assertArrayEquals(refusal(ErrorCode.TIMEOUT, e.getMessage()), wire.toByteArray());
    }

    @Test
    void aClientThatStopsInTheMiddleOfItsHelloGetsTheSame() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        byte[] half = Arrays.copyOf(clientHello(Protocol.VERSION, filled(3)), 10);

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(new FrameReader(thenTimeout(half)), new FrameWriter(wire)));

        assertEquals(ErrorCode.TIMEOUT, e.code());
        assertArrayEquals(refusal(ErrorCode.TIMEOUT, e.getMessage()), wire.toByteArray());
    }

    @Test
    void aClientThatStopsAfterTheHelloOfTheDaemonGetsTheTimeoutAsAnErrorFrame() throws IOException
    {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();

        ProtocolException e = assertThrows(ProtocolException.class, () -> server(filled(9)).perform(
                new FrameReader(thenTimeout(clientHello(Protocol.VERSION, filled(3)))), new FrameWriter(wire)));

        assertEquals(ErrorCode.TIMEOUT, e.code());

        // The daemon has already said "hello": what follows is a frame
        byte[] sent = wire.toByteArray();
        assertArrayEquals(serverHello(Protocol.VERSION, filled(3), filled(9)), Arrays.copyOf(sent, 55));
        FrameReader answer = new FrameReader(new ByteArrayInputStream(Arrays.copyOfRange(sent, 55, sent.length)));
        assertEquals(FrameType.ERROR, answer.next());
        assertEquals(ErrorCode.TIMEOUT, answer.refusal().code());
    }

    @Test
    void aDaemonThatStaysSilentMakesTheClientTimeOutAsAnIoException() throws IOException
    {
        ClientHandshake client = new ClientHandshake(secret);
        client.hello(new FrameWriter(new ByteArrayOutputStream()));

        // What the client does with its timeout is for its caller: it is not a protocol error
        assertThrows(java.net.SocketTimeoutException.class, () -> client.complete(new FrameReader(thenTimeout(new byte[0])), new FrameWriter(new ByteArrayOutputStream())));
    }
}
