package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.JobInfo;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The side of a command that talks to a daemon: the orders (ping, list, kill, stop) and the probe, against a real server and against things that are not one. */
@org.junit.jupiter.api.Timeout(value = 60, unit = java.util.concurrent.TimeUnit.SECONDS)
class DaemonClientTest
{
    private static final byte[] SECRET = new byte[Protocol.SECRET_LENGTH];
    private static final int TIMEOUT = 500;

    private DaemonServer server;
    private Thread serving;
    private final List<Process> processes = new CopyOnWriteArrayList<>();
    private final List<AutoCloseable> toClose = new CopyOnWriteArrayList<>();

    private final DaemonServer.ProcessFactory shell = job ->
    {
        List<Process> started = new java.util.ArrayList<>();

        for(int rank : job.ranks())
        {
            Process process = new ProcessBuilder("sh", "-c", job.spec().className(), "sh", String.valueOf(rank)).redirectErrorStream(true).start();
            processes.add(process);
            started.add(process);
        }

        return started;
    };

    @BeforeAll
    static void secret()
    {
        SECRET[0] = 7;
        assumeTrue(!FMPJRuntimeUtil.OS_NAME.toLowerCase().contains("windows"));
    }

    @AfterEach
    void stop() throws Exception
    {
        if(server != null)
            server.stop();

        if(serving != null)
            serving.join(10_000);

        processes.forEach(Process::destroyForcibly);

        for(AutoCloseable closeable : toClose)
            closeable.close();
    }

    private int startServer()
    {
        server = new DaemonServer(new ServerOptions().bind("127.0.0.1").timeoutMillis(1000).heartbeatMillis(200).productVersion("test"), SECRET, shell);
        server.listen();
        serving = new Thread(server::serve);
        serving.setDaemon(true);
        serving.start();
        return server.port();
    }

    private static DaemonConnector connector(byte[] secret)
    {
        return new DaemonConnector(secret, TIMEOUT, 200);
    }

    /** Something that listens and does what the test says to every connection it gets. */
    private int listener(Behavior behavior) throws IOException
    {
        ServerSocket socket = new ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"));
        toClose.add(socket);
        Thread thread = new Thread(() ->
        {
            while(!socket.isClosed())
            {
                try
                {
                    Socket connection = socket.accept();
                    toClose.add(connection);
                    behavior.serve(connection);
                }
                catch(IOException e)
                {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
        return socket.getLocalPort();
    }

    private interface Behavior
    {
        void serve(Socket connection) throws IOException;
    }

    // ---- Orders to a daemon

    @Test
    void aPingIsAnsweredByARealDaemon() throws Exception
    {
        int port = startServer();

        try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            client.ping();
        }
    }

    @Test
    void theJobsOfADaemonAreListed() throws Exception
    {
        int port = startServer();

        try(TestClient owner = TestClient.connect(port, SECRET); DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            owner.startJob(JobSpec.builder().className("exec sleep 30").device("niodev").nprocs(2).wdir("/tmp").build(), new int[] {0, 1}, List.of("a", "b"));
            owner.next();

            List<JobInfo> jobs = client.listJobs();

            assertEquals(1, jobs.size());
            assertEquals(1, jobs.get(0).id());
            assertEquals(0, jobs.get(0).firstRank());
            assertEquals(1, jobs.get(0).lastRank());
        }
    }

    @Test
    void killingReportsHowManyJobsWereKilled() throws Exception
    {
        int port = startServer();

        try(TestClient owner = TestClient.connect(port, SECRET))
        {
            owner.startJob(JobSpec.builder().className("exec sleep 30").device("niodev").nprocs(1).wdir("/tmp").build(), new int[] {0}, List.of("a"));
            owner.next();

            try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
            {
                assertEquals(0, client.kill(999));
            }

            try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
            {
                assertEquals(1, client.kill(1));
            }
        }
    }

    @Test
    void stoppingADaemonIsAnsweredAndEndsIt() throws Exception
    {
        int port = startServer();

        try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            client.stop();
        }

        serving.join(5000);
        assertFalse(serving.isAlive());
    }

    @Test
    void aDaemonThatDoesNotKnowTheSecretIsNotTrusted() throws Exception
    {
        int port = startServer();
        byte[] other = new byte[Protocol.SECRET_LENGTH];

        ProtocolException e = assertThrows(ProtocolException.class, () -> connector(other).connect("127.0.0.1", port));

        assertEquals(ErrorCode.AUTH, e.code());
    }

    @Test
    void aRefusalOfTheDaemonIsReportedWithItsMessage() throws Exception
    {
        int port = listener(connection ->
        {
            byte[] hello = connection.getInputStream().readNBytes(22);
            assertEquals(22, hello.length);
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ServerHandshake.refuse(new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter(connection.getOutputStream()),
                    ErrorCode.BUSY, "too many connections");
        });

        RefusedException e = assertThrows(RefusedException.class, () -> connector(SECRET).connect("127.0.0.1", port));

        assertEquals(ErrorCode.BUSY, e.code());
    }

    @Test
    void anUnknownHostIsReportedAsSuch()
    {
        assertThrows(UnknownHostException.class, () -> connector(SECRET).connect("no.such.host.invalid", 11030));
    }

    @Test
    void nobodyListeningIsAConnectionRefused() throws Exception
    {
        int port;

        try(ServerSocket free = new ServerSocket(0))
        {
            port = free.getLocalPort();
        }

        assertThrows(java.net.ConnectException.class, () -> connector(SECRET).connect("127.0.0.1", port));
    }

    // ---- The probe: is there a daemon, in the sense that a command needs

    @Test
    void aProbeOfADaemonSaysItIsRunning() throws Exception
    {
        int port = startServer();

        Probe probe = connector(SECRET).probe("127.0.0.1", port);

        assertEquals(Probe.Status.RUNNING, probe.status());
    }

    @Test
    void aProbeOfAPortWhereNobodyListensSaysItIsNotRunning() throws Exception
    {
        int port;

        try(ServerSocket free = new ServerSocket(0))
        {
            port = free.getLocalPort();
        }

        assertEquals(Probe.Status.NOT_RUNNING, connector(SECRET).probe("127.0.0.1", port).status());
    }

    @Test
    void aProbeOfAServerThatSaysNothingGivesUpAfterTheTimeout() throws Exception
    {
        int port = listener(connection -> connection.getInputStream().readAllBytes());
        long begin = System.nanoTime();

        Probe probe = connector(SECRET).probe("127.0.0.1", port);
        long ms = (System.nanoTime() - begin) / 1_000_000;

        assertEquals(Probe.Status.NOT_RUNNING, probe.status());
        assertTrue(ms >= TIMEOUT - 100 && ms < TIMEOUT * 6, "the probe took " + ms + " ms with a timeout of " + TIMEOUT + " ms");
    }

    @Test
    void aProbeOfAServerThatClosesOrSpeaksOtherThingsSaysItIsNotRunning() throws Exception
    {
        int closing = listener(Socket::close);
        int http = listener(connection ->
        {
            connection.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes());
            connection.getOutputStream().flush();
            connection.getInputStream().readAllBytes();
        });

        assertEquals(Probe.Status.NOT_RUNNING, connector(SECRET).probe("127.0.0.1", closing).status());
        assertEquals(Probe.Status.NOT_RUNNING, connector(SECRET).probe("127.0.0.1", http).status());
    }

    @Test
    void aProbeOfADaemonOfFastMpj107SaysThatItCannotBeUsedAndWhy() throws Exception
    {
        // A daemon of 1.0_7 answers with the header of Java serialization and stops itself
        int old = listener(connection ->
        {
            connection.getOutputStream().write(new byte[] {(byte) 0xAC, (byte) 0xED, 0x00, 0x05});
            connection.getOutputStream().flush();
            connection.close();
        });

        Probe probe = connector(SECRET).probe("127.0.0.1", old);

        assertEquals(Probe.Status.REFUSED, probe.status());
        assertTrue(probe.detail().contains("1.0_7"), probe.detail());
    }

    @Test
    void aProbeOfTheClientItselfWhenTcpConnectsASocketToItselfSaysItIsNotRunning() throws Exception
    {
        int echo = listener(connection ->
        {
            byte[] buffer = new byte[256];
            int n;

            while((n = connection.getInputStream().read(buffer)) >= 0)
            {
                connection.getOutputStream().write(buffer, 0, n);
                connection.getOutputStream().flush();
            }
        });

        Probe probe = connector(SECRET).probe("127.0.0.1", echo);

        assertEquals(Probe.Status.NOT_RUNNING, probe.status());
        assertTrue(probe.detail().contains("itself"), probe.detail());
    }

    @Test
    void aProbeOfADaemonWithAnotherSecretSaysItWasRefusedAndWhy() throws Exception
    {
        int port = startServer();

        Probe probe = connector(new byte[Protocol.SECRET_LENGTH]).probe("127.0.0.1", port);

        assertEquals(Probe.Status.REFUSED, probe.status());
        assertTrue(probe.detail().contains("secret"), probe.detail());
    }

    @Test
    void aProbeOfADaemonOfAnotherVersionSaysItWasRefusedWithTheVersions() throws Exception
    {
        int port = listener(connection ->
        {
            connection.getInputStream().readNBytes(22);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            byte[] text = "protocol version mismatch: this daemon (FastMPJ 9.9.9) speaks version 99, the client speaks version 1".getBytes();
            out.write(Protocol.DAEMON_MAGIC);
            out.writeShort(99);
            out.writeByte(1);
            out.writeByte(ErrorCode.VERSION.code());
            out.writeShort(text.length);
            out.write(text);
            connection.getOutputStream().write(bytes.toByteArray());
            connection.getOutputStream().flush();
        });

        Probe probe = connector(SECRET).probe("127.0.0.1", port);

        assertEquals(Probe.Status.REFUSED, probe.status());
        assertTrue(probe.detail().contains("version 99"), probe.detail());
    }

    @Test
    void aBusyDaemonIsStillRunning() throws Exception
    {
        int port = listener(connection ->
        {
            connection.getInputStream().readNBytes(22);
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ServerHandshake.refuse(new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter(connection.getOutputStream()),
                    ErrorCode.BUSY, "too many connections");
        });

        Probe probe = connector(SECRET).probe("127.0.0.1", port);

        assertEquals(Probe.Status.RUNNING, probe.status());
        assertTrue(probe.detail().contains("too many connections"), probe.detail());
    }

    @Test
    void aProbeOfAnUnknownHostIsAnException()
    {
        assertThrows(UnknownHostException.class, () -> connector(SECRET).probe("no.such.host.invalid", 11030));
    }

    @Test
    void everyProbeLeavesTheConnectionClosed() throws Exception
    {
        int port = startServer();

        for(int i = 0; i < 30; i++)
            connector(SECRET).probe("127.0.0.1", port);

        // A daemon with 30 connections that stay open is a leak of the client: the server can tell
        try(TestClient client = TestClient.connect(port, SECRET))
        {
            client.send(FrameType.LIST_JOBS);
            assertEquals("[]", client.next().text);
        }

        long deadline = System.nanoTime() + 3_000_000_000L;

        while(Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("fmpjd-connection")).count() > 1 && System.nanoTime() < deadline)
            Thread.sleep(20);

        assertTrue(Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("fmpjd-connection")).count() <= 1, "connections of the probes are still open");
    }

    // ---- A daemon that is right in the handshake and wrong after it

    /** A daemon that completes the handshake as the real one does and then does what the test says instead of answering. */
    private int daemonThatThen(java.util.function.Consumer<es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter> answer) throws IOException
    {
        return listener(connection ->
        {
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader in = new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader(connection.getInputStream());
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter out = new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter(connection.getOutputStream());
            new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ServerHandshake(SECRET, "test").perform(in, out);
            in.next();
            answer.accept(out);
            connection.getInputStream().readAllBytes();
        });
    }

    @Test
    void anErrorOfTheDaemonInsteadOfTheAnswerToAnOrderIsARefusalWithItsCodeAndMessage() throws Exception
    {
        int port = daemonThatThen(out ->
        {
            try
            {
                out.error(ErrorCode.UNSUPPORTED, "not here");
                out.flush();
            }
            catch(IOException e)
            {
                throw new java.io.UncheckedIOException(e);
            }
        });

        try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            RefusedException e = assertThrows(RefusedException.class, client::ping);

            assertEquals(ErrorCode.UNSUPPORTED, e.code());
            assertEquals("not here", e.getMessage());
        }
    }

    @Test
    void aFrameThatIsNotTheAnswerToAnOrderIsMalformed() throws Exception
    {
        int port = daemonThatThen(out ->
        {
            try
            {
                out.send(FrameType.JOB_FINISHED);
                out.flush();
            }
            catch(IOException e)
            {
                throw new java.io.UncheckedIOException(e);
            }
        });

        try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            ProtocolException e = assertThrows(ProtocolException.class, client::ping);

            assertEquals(ErrorCode.MALFORMED, e.code());
        }
    }

    @Test
    void heartbeatsBeforeTheAnswerAreNotTheAnswer() throws Exception
    {
        int port = daemonThatThen(out ->
        {
            try
            {
                out.heartbeat();
                out.heartbeat();
                out.send(FrameType.PONG);
                out.flush();
            }
            catch(IOException e)
            {
                throw new java.io.UncheckedIOException(e);
            }
        });

        try(DaemonClient client = connector(SECRET).connect("127.0.0.1", port))
        {
            client.ping();
        }
    }

    @Test
    void aProbeOfADaemonThatRejectsTheClientAfterTheHandshakeExplainsThatTheSecretDiffers() throws Exception
    {
        int port = daemonThatThen(out ->
        {
            try
            {
                out.error(ErrorCode.AUTH, "authentication failed");
                out.flush();
            }
            catch(IOException e)
            {
                throw new java.io.UncheckedIOException(e);
            }
        });

        Probe probe = connector(SECRET).probe("127.0.0.1", port);

        assertEquals(Probe.Status.REFUSED, probe.status());
        assertTrue(probe.detail().contains("rejected the secret") && probe.detail().contains("secret file"), probe.detail());
    }
}
