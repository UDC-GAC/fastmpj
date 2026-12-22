package es.udc.gac.fastmpj.it;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import es.udc.gac.fastmpj.it.harness.FakeServer;
import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Secrets;
import es.udc.gac.fastmpj.it.harness.Wait;
import es.udc.gac.fastmpj.it.harness.WireClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The protocol of the daemons, checked from the outside: a client written from the
 * specification ({@link WireClient}) talks bytes to a real daemon, and the real commands talk to servers that are
 * not daemons ({@link FakeServer}). What a daemon must do with what it should not receive, and what a client must do
 * with a server that is not a daemon, is as important as the happy path.
 *
 * <p>The configuration of the class makes the limits small so that the tests are quick: 2 s to complete a handshake
 * or an order, and 1 s between heartbeats (so 3 s of silence lose a connection).
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonProtocolIT
{
    private static final Duration PATIENCE = Duration.ofSeconds(8);
    private static final String LOCAL = "127.0.0.1";

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static byte[] key;

    int port;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
        fastmpj.setProperty("fmpjBootstrap", "manual");
        key = Secrets.read(fastmpj.secretFile());
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @BeforeEach
    void defaults()
    {
        fastmpj.setProperty("fmpjDaemonTimeout", "2");
        fastmpj.setProperty("fmpjHeartbeatInterval", "1");
        fastmpj.setProperty("fmpjDaemonMaxConnections", "256");
    }

    @AfterEach
    void killLeftovers()
    {
        fastmpj.killAll();
    }

    private void startDaemon()
    {
        port = Ports.free();
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));
        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan().contains("fmpjd running on port")), "the daemon did not start on port " + port);
    }

    private Result scan()
    {
        return scanPort(port);
    }

    private Result scanPort(int onPort)
    {
        return fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(onPort));
    }

    private WireClient open()
    {
        return WireClient.open(LOCAL, port, key, PATIENCE);
    }

    private void assertStillServing(String after)
    {
        try(WireClient client = open())
        {
            client.send(WireClient.PING, new byte[0]);
            assertEquals(WireClient.PONG, client.readFrame(WireClient.PONG).type(), "the daemon does not answer a ping after " + after);
        }
    }

    @Test
    void aClientThatSpeaksTheProtocolGetsItsPingAnswered()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.PING, new byte[0]);

            assertEquals(0, client.readFrame(WireClient.PONG).payload().length);
        }
    }

    @Test
    void aClientThatDoesNotKnowTheSecretIsRefused()
    {
        startDaemon();
        byte[] other = new byte[Secrets.LENGTH];
        other[0] = 1;

        try(WireClient client = WireClient.connect(LOCAL, port, PATIENCE))
        {
            client.sendHello(WireClient.PROTOCOL_VERSION);
            WireClient.ServerHello hello = client.readServerHello();
            assertNull(hello.error(), "the handshake itself must not be refused: the proof comes after it");

            client.sendProof(other, hello);
            client.send(WireClient.PING, new byte[0]);

            WireClient.Error error = client.readError();
            assertEquals(WireClient.AUTH, error.code(), error.toString());
            assertTrue(client.closedByPeer(PATIENCE), "the daemon went on talking to a client that failed the authentication");
        }

        assertStillServing("refusing a wrong proof");
    }

    @Test
    void aProofIsOnlyValidForTheNonceOfItsOwnConnection()
    {
        startDaemon();

        try(WireClient first = WireClient.connect(LOCAL, port, PATIENCE); WireClient second = WireClient.connect(LOCAL, port, PATIENCE))
        {
            first.sendHello(WireClient.PROTOCOL_VERSION);
            second.sendHello(WireClient.PROTOCOL_VERSION);
            WireClient.ServerHello hello = first.readServerHello();
            WireClient.ServerHello other = second.readServerHello();

            assertFalse(java.util.Arrays.equals(hello.nonce(), other.nonce()), "the daemon repeats its nonce");

            // The proof computed for the first connection is replayed on the second one
            second.sendProof(key, hello);
            second.send(WireClient.PING, new byte[0]);

            assertEquals(WireClient.AUTH, second.readError().code());
        }
    }

    @Test
    void aConnectionThatDoesNotStartWithTheMagicOfAClientIsRefused()
    {
        startDaemon();

        try(WireClient client = WireClient.connect(LOCAL, port, PATIENCE))
        {
            client.sendRaw("GET / HTTP/1.1\r\nHost: daemon\r\n\r\n".getBytes(StandardCharsets.US_ASCII));

            WireClient.ServerHello answer = client.readServerHello();

            assertEquals(WireClient.MALFORMED, answer.error().code(), String.valueOf(answer.error()));
            assertTrue(client.closedByPeer(PATIENCE));
        }

        assertStillServing("a client with the wrong magic");
    }

    @Test
    void aClientThatSpeaksOtherVersionIsToldWhichOnesDiffer()
    {
        startDaemon();

        try(WireClient client = WireClient.connect(LOCAL, port, PATIENCE))
        {
            client.sendHello(2);

            WireClient.ServerHello answer = client.readServerHello();

            assertEquals(WireClient.PROTOCOL_VERSION, answer.version(), "the daemon says which version it speaks, so that the client can report it");
            assertEquals(WireClient.VERSION, answer.error().code(), String.valueOf(answer.error()));
            assertTrue(answer.error().message().contains("version"), answer.error().message());
            assertTrue(answer.error().message().contains(String.valueOf(WireClient.PROTOCOL_VERSION)) && answer.error().message().contains("2"),
                    "the message has to name both versions: " + answer.error().message());
            assertTrue(client.closedByPeer(PATIENCE));
        }

        assertStillServing("a client of another version");
    }

    @Test
    void aFrameOfAnUnknownTypeIsRefusedAndTheConnectionClosed()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(0x7E, new byte[0]);

            WireClient.Error error = client.readError();

            assertEquals(WireClient.MALFORMED, error.code(), error.toString());
            assertTrue(client.closedByPeer(PATIENCE));
        }

        assertStillServing("a frame of an unknown type");
    }

    @Test
    void aFrameThatClaimsMoreThanTheLimitIsRefusedBeforeItsPayloadIsRead()
    {
        startDaemon();

        try(WireClient client = open())
        {
            // Only the header is sent: a daemon that waits for the payload, or that allocates it, never answers
            client.sendHeader(WireClient.PING, WireClient.MAX_PAYLOAD + 1L);

            WireClient.Error error = client.readError();

            assertEquals(WireClient.TOO_LARGE, error.code(), error.toString());
            assertTrue(client.closedByPeer(PATIENCE));
        }

        try(WireClient client = open())
        {
            // A length that is negative as a signed number is also above the limit
            client.sendHeader(WireClient.PING, 0xFFFF_FFFFL);

            assertEquals(WireClient.TOO_LARGE, client.readError().code());
        }

        assertStillServing("frames above the limit");
    }

    @Test
    void aFrameWithAPayloadItDoesNotExpectIsRefused()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.PING, new byte[] {1, 2, 3});

            assertEquals(WireClient.MALFORMED, client.readError().code());
            assertTrue(client.closedByPeer(PATIENCE));
        }

        assertStillServing("a ping with a payload");
    }

    @Test
    void aConnectionThatSaysNothingIsClosedAfterTheTimeoutWithoutBlockingOthers()
    {
        startDaemon();

        try(WireClient mute = WireClient.connect(LOCAL, port, PATIENCE))
        {
            long start = System.nanoTime();

            // A daemon with one thread for everything would not answer anybody until the mute client gave up
            Result other = scan();
            assertTrue(other.contains("fmpjd running on port"), other.toString());
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 1800, "the daemon was blocked by a client that says nothing: " + other.elapsed());

            WireClient.ServerHello answer = mute.readServerHello();
            long waited = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals(WireClient.TIMEOUT, answer.error().code(), String.valueOf(answer.error()));
            assertTrue(waited >= 1500 && waited < 5000, "the connection was closed after " + waited + " ms, with a timeout of 2000 ms");
            assertTrue(mute.closedByPeer(PATIENCE));
        }
    }

    @Test
    void aClientThatStopsAfterTheHelloIsClosedAfterTheTimeout()
    {
        startDaemon();

        try(WireClient half = WireClient.connect(LOCAL, port, PATIENCE))
        {
            half.sendHello(WireClient.PROTOCOL_VERSION);
            WireClient.ServerHello hello = half.readServerHello();
            assertNull(hello.error());

            // The proof never comes
            WireClient.Error error = half.readError();

            assertEquals(WireClient.TIMEOUT, error.code(), error.toString());
            assertTrue(half.closedByPeer(PATIENCE));
        }
    }

    @Test
    void onlySixteenConnectionsCanBeInTheHandshakeAtTheSameTime() throws InterruptedException
    {
        startDaemon();
        List<WireClient> waiting = new ArrayList<>();

        try
        {
            for(int i = 0; i < 16; i++)
                waiting.add(WireClient.connect(LOCAL, port, PATIENCE));

            // The daemon needs a moment to take them all, and they are kept for 2 s at most
            Thread.sleep(500);

            try(WireClient one = WireClient.connect(LOCAL, port, PATIENCE))
            {
                one.sendHello(WireClient.PROTOCOL_VERSION);
                WireClient.ServerHello answer = one.readServerHello();

                assertEquals(WireClient.BUSY, answer.error().code(), "the connection 17 of the handshake should be refused: " + answer.error());
                assertTrue(one.closedByPeer(PATIENCE));
            }
        }
        finally
        {
            waiting.forEach(WireClient::close);
        }

        assertTrue(Wait.until(Duration.ofSeconds(10), () ->
        {
            try(WireClient client = open())
            {
                client.send(WireClient.PING, new byte[0]);
                return client.readFrame(WireClient.PONG) != null;
            }
            catch(AssertionError e)
            {
                return false;
            }
        }), "the daemon does not serve again after the connections of the handshake were closed");
    }

    @Test
    void theLimitOfConnectionsIsEnforcedAndFreedWhenOneCloses()
    {
        fastmpj.setProperty("fmpjDaemonMaxConnections", "4");
        startDaemon();
        List<WireClient> open = new ArrayList<>();

        try
        {
            for(int i = 0; i < 4; i++)
                open.add(open());

            try(WireClient fifth = WireClient.connect(LOCAL, port, PATIENCE))
            {
                fifth.sendHello(WireClient.PROTOCOL_VERSION);
                WireClient.ServerHello answer = fifth.readServerHello();

                assertEquals(WireClient.BUSY, answer.error().code(), "the fifth connection should be refused: " + answer.error());
            }

            open.remove(0).close();

            assertTrue(Wait.until(Duration.ofSeconds(5), () ->
            {
                try(WireClient client = open())
                {
                    client.send(WireClient.PING, new byte[0]);
                    return client.readFrame(WireClient.PONG) != null;
                }
                catch(AssertionError e)
                {
                    return false;
                }
            }), "the slot of a closed connection was not freed");
        }
        finally
        {
            open.forEach(WireClient::close);
        }
    }

    @Test
    void aConnectionWithoutTrafficIsClosedAfterThreeIntervalsOfHeartbeat()
    {
        startDaemon();

        try(WireClient idle = open())
        {
            // The proof of the client travels with its first frame, so something has to be sent for the daemon to have a client
            idle.send(WireClient.HEARTBEAT, new byte[0]);
            long start = System.nanoTime();

            WireClient.Error error = idle.readError();
            long waited = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals(WireClient.TIMEOUT, error.code(), error.toString());
            assertTrue(waited >= 2500 && waited < 6000, "an idle connection was closed after " + waited + " ms, the limit is 3 intervals of 1000 ms");
        }
    }

    @Test
    void heartbeatsKeepAConnectionOpenLongerThanTheLimit() throws InterruptedException
    {
        startDaemon();

        try(WireClient client = open())
        {
            // 6 s are twice the limit of silence (3 intervals): every heartbeat counts as traffic
            for(int i = 0; i < 6; i++)
            {
                client.send(WireClient.HEARTBEAT, new byte[0]);
                Thread.sleep(1000);
            }

            client.send(WireClient.PING, new byte[0]);

            assertEquals(WireClient.PONG, client.readFrame(WireClient.PONG).type());
        }
    }

    @Test
    void anIdleDaemonListsNoJobs()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.LIST_JOBS, new byte[0]);

            // The list is a u32 with the number of jobs, followed by each of them
            assertEquals(java.util.Arrays.toString(new byte[4]), java.util.Arrays.toString(client.readFrame(WireClient.JOBS).payload()));
        }
    }

    @Test
    void killingAllTheJobsOfAnIdleDaemonKillsNone()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.KILL, WireClient.u64(0));

            assertEquals(java.util.Arrays.toString(new byte[4]), java.util.Arrays.toString(client.readFrame(WireClient.DONE).payload()),
                    "Done carries the number of jobs that were killed");
        }
    }

    @Test
    void killingAJobThatDoesNotExistKillsNone()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.KILL, WireClient.u64(999));

            assertEquals(java.util.Arrays.toString(new byte[4]), java.util.Arrays.toString(client.readFrame(WireClient.DONE).payload()));
        }

        assertStillServing("an order to kill a job that does not exist");
    }

    @Test
    void aCancelOfAJobThatTheConnectionDoesNotOwnIsRefused()
    {
        startDaemon();

        try(WireClient client = open())
        {
            // Only the connection that started a job can cancel it: this one has started nothing
            client.send(WireClient.CANCEL_JOB, WireClient.u64(1));

            assertEquals(WireClient.UNSUPPORTED, client.readError().code());
        }

        assertStillServing("a cancel of a job of nobody");
    }

    @Test
    void aStopOrderIsAnsweredAndTheDaemonEnds()
    {
        startDaemon();

        try(WireClient client = open())
        {
            client.send(WireClient.STOP, new byte[0]);

            assertEquals(WireClient.DONE, client.readFrame(WireClient.DONE).type());
        }

        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "the daemon is still running after a stop order");
    }

    /**
     * What the real commands do with something that listens where a daemon should and is not one: a program that hangs
     * (a ping without timeout waits for ever) and the client itself, when TCP connects a socket to itself, which the
     * client took for a daemon that answers.
     */
    @ParameterizedTest(name = "scan of a server that is {0}")
    @EnumSource(value = FakeServer.Behavior.class, names = {"MUTE", "ECHO"})
    void scanSaysNoDaemonIsRunningWhereSomethingThatDoesNotAnswerOrEchoesListens(FakeServer.Behavior behavior)
    {
        assertScanSaysNoDaemon(behavior);
    }

    /** Already true, and it must stay true. */
    @ParameterizedTest(name = "scan of a server that is {0}")
    @EnumSource(value = FakeServer.Behavior.class, names = {"CLOSE", "NOT_A_DAEMON"})
    void scanSaysNoDaemonIsRunningWhereSomethingElseListens(FakeServer.Behavior behavior)
    {
        assertScanSaysNoDaemon(behavior);
    }

    private void assertScanSaysNoDaemon(FakeServer.Behavior behavior)
    {
        try(FakeServer fake = FakeServer.start(behavior))
        {
            Result result = scanPort(fake.port());

            assertFalse(result.timedOut(), "scan waited for ever for a server that does not answer\n" + result);
            assertTrue(result.contains("fmpjd NOT running on port " + fake.port()), result.toString());
            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.elapsed().toMillis() < 8000, "scan took " + result.elapsed().toMillis() + " ms with a timeout of 2000 ms");
        }
    }

    @Test
    void scanTellsWhyADaemonOfAnotherVersionIsNotUsable()
    {
        try(FakeServer fake = FakeServer.start(FakeServer.Behavior.VERSION_ERROR))
        {
            Result result = scanPort(fake.port());

            assertEquals(3, result.exitCode(), result.toString());
            assertTrue(result.contains("version"), result.toString());
            assertTrue(result.contains("99"), "the output has to say which version the daemon speaks\n" + result);
        }
    }

    @Test
    void theHandshakeOfTheClientHasTheFormOfTheSpecification()
    {
        try(FakeServer fake = FakeServer.start(FakeServer.Behavior.MUTE))
        {
            scanPort(fake.port());

            byte[] hello = fake.received();

            assertTrue(hello.length >= 22, "the client sent " + hello.length + " bytes");
            assertEquals("FMPC", new String(hello, 0, 4, StandardCharsets.US_ASCII));
            assertEquals(WireClient.PROTOCOL_VERSION, ((hello[4] & 0xFF) << 8) | (hello[5] & 0xFF));
            assertTrue(java.util.stream.IntStream.range(6, 22).anyMatch(i -> hello[i] != 0), "the nonce is zeros");
        }
    }

    @Test
    void everyConnectionOfTheClientUsesANewNonce()
    {
        try(FakeServer fake = FakeServer.start(FakeServer.Behavior.MUTE))
        {
            scanPort(fake.port());
            scanPort(fake.port());

            byte[] sent = fake.received();

            assertTrue(sent.length >= 44, "two scans sent " + sent.length + " bytes");
            assertFalse(java.util.Arrays.equals(java.util.Arrays.copyOfRange(sent, 6, 22), java.util.Arrays.copyOfRange(sent, 28, 44)),
                    "the client repeated its nonce");
        }
    }
}
