package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonClient;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.ServerOptions;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The commands that ask or tell many daemons something (fmpjdtrace, fmpjdkilljobs, fmpjdallexit), against real daemons that
 * listen on the loopback addresses 127.0.0.n, all of them on one port as the nodes of a cluster are. The nodes that must time out
 * are sockets that accept the connection and say nothing, so a command that visits the nodes one at a time takes the sum of
 * their timeouts and one that visits them together takes one.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class NodeCommandsTest
{
    private static final byte[] SECRET = new byte[Protocol.SECRET_LENGTH];
    private static final int TIMEOUT_MILLIS = 1000;

    private final List<DaemonServer> servers = new CopyOnWriteArrayList<>();
    private final List<Thread> serving = new CopyOnWriteArrayList<>();
    private final List<ServerSocket> silent = new CopyOnWriteArrayList<>();
    private final List<DaemonClient> owners = new CopyOnWriteArrayList<>();
    private final List<Process> processes = new CopyOnWriteArrayList<>();
    private int port;
    private PrintStream originalOut;
    private ByteArrayOutputStream captured;

    @BeforeEach
    void setUp() throws IOException
    {
        SECRET[0] = 5;

        // Only Linux has the whole of 127.0.0.0/8 on the loopback interface
        try(ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.2")))
        {
            port = probe.getLocalPort();
        }
        catch(IOException e)
        {
            assumeTrue(false, "127.0.0.2 cannot be bound: " + e);
        }

        originalOut = System.out;
        captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        System.setOut(originalOut);
        FMPJTrace.OUTPUT = true;
        FMPJAllExit.DETAILED_OUTPUT = true;

        // The job of a client that is closed is cancelled
        owners.forEach(DaemonClient::close);

        for(DaemonServer server : servers)
            server.stop();

        processes.forEach(Process::destroyForcibly);

        for(Thread thread : serving)
            thread.join(10_000);

        for(ServerSocket socket : silent)
            socket.close();
    }

    private static String address(int n)
    {
        return "127.0.0." + n;
    }

    private String daemon(int n) throws IOException
    {
        DaemonServer server = new DaemonServer(new ServerOptions().port(port).bind(address(n)).timeoutMillis(TIMEOUT_MILLIS).heartbeatMillis(200)
                .productVersion("test"), SECRET, job -> List.of());
        server.listen();
        Thread thread = new Thread(server::serve, "test-daemon-" + n);
        thread.setDaemon(true);
        thread.start();
        servers.add(server);
        serving.add(thread);

        return address(n);
    }

    /** A daemon whose ranks are the shell command that is the "class" of the job. */
    private String daemonThatRuns(int n) throws IOException
    {
        DaemonServer server = new DaemonServer(new ServerOptions().port(port).bind(address(n)).timeoutMillis(TIMEOUT_MILLIS).heartbeatMillis(200)
                .productVersion("test"), SECRET, job ->
                {
                    List<Process> started = new ArrayList<>();

                    for(int rank : job.ranks())
                    {
                        Process process = new ProcessBuilder("sh", "-c", job.spec().className(), "sh", String.valueOf(rank)).redirectErrorStream(true).start();
                        processes.add(process);
                        started.add(process);
                    }

                    return started;
                });
        server.listen();
        Thread thread = new Thread(server::serve, "test-daemon-runs-" + n);
        thread.setDaemon(true);
        thread.start();
        servers.add(server);
        serving.add(thread);

        return address(n);
    }

    /** Starts a rank that sleeps on the daemon and waits until the daemon lists the job; the job lives while the test does. */
    private void startSleepingJob(String node) throws Exception
    {
        DaemonClient owner = connector().connect(node, port);
        owners.add(owner);
        JobSpec spec = JobSpec.builder().className("sleep 60").device("niodev").nprocs(1).wdir("/tmp").build();
        owner.out().send(FrameType.START_JOB, StartJobCodec.encode(spec, new int[] {0}, List.of(node)));
        owner.out().flush();

        for(int i = 0; i < 500; i++)
        {
            try(DaemonClient watcher = connector().connect(node, port))
            {
                if(!watcher.listJobs().isEmpty())
                    return;
            }

            Thread.sleep(10);
        }

        throw new AssertionError("the daemon of " + node + " did not start the job");
    }

    /** A daemon of another user: it has another secret, so it refuses this client. */
    private String daemonOfAnotherUser(int n) throws IOException
    {
        byte[] other = new byte[Protocol.SECRET_LENGTH];
        other[0] = 77;
        DaemonServer server = new DaemonServer(new ServerOptions().port(port).bind(address(n)).timeoutMillis(TIMEOUT_MILLIS).heartbeatMillis(200)
                .productVersion("test"), other, job -> List.of());
        server.listen();
        Thread thread = new Thread(server::serve, "test-daemon-other-" + n);
        thread.setDaemon(true);
        thread.start();
        servers.add(server);
        serving.add(thread);

        return address(n);
    }

    /** A node that accepts the connection and never answers. */
    private String silentNode(int n) throws IOException
    {
        silent.add(new ServerSocket(port, 50, InetAddress.getByName(address(n))));

        return address(n);
    }

    private static DaemonConnector connector()
    {
        return new DaemonConnector(SECRET, TIMEOUT_MILLIS, 200);
    }

    private List<String> output()
    {
        return List.of(captured.toString(StandardCharsets.UTF_8).split("\n")).stream().filter(l -> !l.isEmpty()).collect(Collectors.toList());
    }

    /** What the commands print for each node, without the lines of the header and the footer. */
    private List<String> nodeLines()
    {
        return output().stream().filter(l -> !l.startsWith("#") && !l.startsWith("---") && !l.startsWith("===")).collect(Collectors.toList());
    }

    private static long millis(Runnable work)
    {
        long start = System.nanoTime();
        work.run();

        return (System.nanoTime() - start) / 1_000_000;
    }

    private List<String> silentNodes(int count) throws IOException
    {
        List<String> nodes = new ArrayList<>();

        for(int i = 0; i < count; i++)
            nodes.add(silentNode(100 + i));

        return nodes;
    }

    // ---- fmpjdtrace

    @Test
    void traceSaysWhatEveryNodeAnswersInTheOrderOfTheList() throws IOException
    {
        List<String> nodes = List.of(daemon(11), address(60), daemon(12), "no.such.host.invalid");

        int running = FMPJTrace.traceDaemons(nodes, port, connector(), 4);

        assertEquals(2, running);
        assertEquals(List.of("127.0.0.11: fmpjd running on port " + port, "127.0.0.60: fmpjd NOT running on port " + port,
                "127.0.0.12: fmpjd running on port " + port, "no.such.host.invalid: is not possible! (Host no.such.host.invalid is unknown)"), nodeLines());
    }

    @Test
    void traceListsTheJobsOfEachDaemonUnderIt() throws Exception
    {
        List<String> nodes = List.of(daemonThatRuns(11), daemon(12));
        startSleepingJob(nodes.get(0));

        assertEquals(2, FMPJTrace.traceDaemons(nodes, port, connector(), 2));
        assertEquals(3, nodeLines().size(), nodeLines().toString());
        assertEquals("127.0.0.11: fmpjd running on port " + port, nodeLines().get(0));
        assertTrue(nodeLines().get(1).startsWith("  job ") && nodeLines().get(1).contains(": ranks 0-0, started "), nodeLines().toString());
        assertEquals("127.0.0.12: fmpjd running on port " + port, nodeLines().get(2));
    }

    @Test
    void traceSaysThatADaemonRefusesThisClient() throws IOException
    {
        assertEquals(0, FMPJTrace.traceDaemons(List.of(daemonOfAnotherUser(11)), port, connector(), 1));
        assertEquals(1, nodeLines().size());
        assertTrue(nodeLines().get(0).startsWith("127.0.0.11: fmpjd on port " + port + " refused this client: "), nodeLines().toString());
    }

    @Test
    void traceDoesNotPrintWhenTheOutputIsOff() throws IOException
    {
        FMPJTrace.OUTPUT = false;

        assertEquals(2, FMPJTrace.traceDaemons(List.of(daemon(11), daemon(12), address(60)), port, connector(), 3));
        assertEquals(List.of(), output());
    }

    @Test
    void traceWaitsForTheNodesThatDoNotAnswerAtTheSameTime() throws IOException
    {
        List<String> nodes = silentNodes(5);

        long taken = millis(() -> assertEquals(0, FMPJTrace.traceDaemons(nodes, port, connector(), 5)));

        // One after the other it takes five timeouts, 5 s
        assertTrue(taken < 3000, "took " + taken + " ms");
        assertEquals(5, nodeLines().size());
        assertTrue(nodeLines().stream().allMatch(l -> l.endsWith("fmpjd NOT running on port " + port)), nodeLines().toString());
        assertEquals(nodes, nodeLines().stream().map(l -> l.substring(0, l.indexOf(':'))).collect(Collectors.toList()));
    }

    @Test
    void traceNeverTalksToMoreNodesThanTheLimitAtOnce() throws IOException
    {
        List<String> nodes = silentNodes(3);

        long taken = millis(() -> FMPJTrace.traceDaemons(nodes, port, connector(), 1));

        // With one at a time, three timeouts of one second
        assertTrue(taken >= 2800, "took " + taken + " ms");
    }

    @Test
    void traceDoesNotPauseBetweenNodes() throws IOException
    {
        List<String> nodes = new ArrayList<>();

        for(int i = 0; i < 30; i++)
            nodes.add(daemon(11 + i));

        long taken = millis(() -> assertEquals(30, FMPJTrace.traceDaemons(nodes, port, connector(), 8)));

        // The old command waited a quarter of a second for each node: 7.5 s
        assertTrue(taken < 3000, "took " + taken + " ms");
    }

    // ---- fmpjdkilljobs

    @Test
    void killJobsSaysWhatEveryNodeAnswersInTheOrderOfTheList() throws IOException
    {
        List<String> nodes = List.of(daemon(11), address(60), daemon(12), "no.such.host.invalid");

        int killed = FMPJKillJobs.killJobs(nodes, port, 0, connector(), 4);

        assertEquals(0, killed);
        assertEquals(List.of("127.0.0.11: fmpjd is killing jobs...done!", "127.0.0.60: fmpjd is killing jobs...is not possible! (No fmpjd is running on port " + port + ")",
                "127.0.0.12: fmpjd is killing jobs...done!", "no.such.host.invalid: fmpjd is killing jobs...is not possible! (Host no.such.host.invalid is unknown)"),
                nodeLines());
    }

    @Test
    void killJobsAddsUpTheJobsThatEveryDaemonKilled() throws Exception
    {
        List<String> nodes = List.of(daemonThatRuns(11), daemon(12), daemonThatRuns(13));
        startSleepingJob(nodes.get(0));
        startSleepingJob(nodes.get(2));

        assertEquals(2, FMPJKillJobs.killJobs(nodes, port, 0, connector(), 3));
        assertEquals(List.of("127.0.0.11: fmpjd is killing jobs...done!", "127.0.0.12: fmpjd is killing jobs...done!", "127.0.0.13: fmpjd is killing jobs...done!"), nodeLines());
    }

    @Test
    void killJobsSaysThatADaemonRefusesThisClient() throws IOException
    {
        assertEquals(0, FMPJKillJobs.killJobs(List.of(daemonOfAnotherUser(11)), port, 0, connector(), 1));
        assertEquals(1, nodeLines().size());
        assertTrue(nodeLines().get(0).startsWith("127.0.0.11: fmpjd is killing jobs...is not possible! ("), nodeLines().toString());
        assertTrue(nodeLines().get(0).contains("secret"), nodeLines().toString());
    }

    @Test
    void killJobsOfOneJobThatIsNotThereSaysSo() throws IOException
    {
        assertEquals(0, FMPJKillJobs.killJobs(List.of(daemon(11)), port, 77, connector(), 1));
        assertEquals(List.of("127.0.0.11: fmpjd is killing job 77...is not possible! (There is no job 77 in this daemon)"), nodeLines());
    }

    @Test
    void killJobsWaitsForTheNodesThatDoNotAnswerAtTheSameTime() throws IOException
    {
        List<String> nodes = silentNodes(5);

        long taken = millis(() -> FMPJKillJobs.killJobs(nodes, port, 0, connector(), 5));

        assertTrue(taken < 3000, "took " + taken + " ms");
        assertEquals(5, nodeLines().size());
    }

    @Test
    void killJobsNeverTalksToMoreNodesThanTheLimitAtOnce() throws IOException
    {
        List<String> nodes = silentNodes(3);

        long taken = millis(() -> FMPJKillJobs.killJobs(nodes, port, 0, connector(), 1));

        assertTrue(taken >= 2800, "took " + taken + " ms");
    }

    @Test
    void killJobsDoesNotPauseBetweenNodes() throws IOException
    {
        List<String> nodes = new ArrayList<>();

        for(int i = 0; i < 30; i++)
            nodes.add(daemon(11 + i));

        long taken = millis(() -> FMPJKillJobs.killJobs(nodes, port, 0, connector(), 8));

        // The old command waited a quarter of a second for each node: 7.5 s
        assertTrue(taken < 3000, "took " + taken + " ms");
        assertEquals(30, nodeLines().size());
    }

    // ---- fmpjdallexit

    @Test
    void allExitStopsEveryDaemonAndSaysWhatHappenedToEachInTheOrderOfTheList() throws Exception
    {
        List<String> nodes = List.of(daemon(11), address(60), daemon(12), "no.such.host.invalid", daemon(13));

        int stopped = FMPJAllExit.stopDaemons(nodes, port, connector(), 3);

        assertEquals(3, stopped);
        assertEquals(List.of("127.0.0.11: Stopping fmpjd on port " + port + "...stopped",
                "127.0.0.60: Stopping fmpjd on port " + port + "...is not possible! (No fmpjd is running on port " + port + ")",
                "127.0.0.12: Stopping fmpjd on port " + port + "...stopped",
                "no.such.host.invalid: Stopping fmpjd on port " + port + "...is not possible! (Host no.such.host.invalid is unknown)",
                "127.0.0.13: Stopping fmpjd on port " + port + "...stopped"), nodeLines());

        // They are gone by the time the command returns
        for(String node : List.of(address(11), address(12), address(13)))
            assertEquals(Probe.Status.NOT_RUNNING, connector().probe(node, port).status(), node);
    }

    @Test
    void allExitSaysThatADaemonRefusesThisClientAndLeavesItRunning() throws IOException
    {
        assertEquals(0, FMPJAllExit.stopDaemons(List.of(daemonOfAnotherUser(11)), port, connector(), 1));
        assertEquals(1, nodeLines().size());
        assertTrue(nodeLines().get(0).startsWith("127.0.0.11: Stopping fmpjd on port " + port + "...is not possible! ("), nodeLines().toString());
        assertTrue(nodeLines().get(0).contains("secret"), nodeLines().toString());
    }

    @Test
    void allExitWithTheDetailOffPrintsOnlyTheHeaderAndTheFooter() throws IOException
    {
        FMPJAllExit.DETAILED_OUTPUT = false;

        assertEquals(2, FMPJAllExit.stopDaemons(List.of(daemon(11), daemon(12)), port, connector(), 2));
        assertEquals(List.of(), nodeLines());
        assertTrue(output().stream().anyMatch(l -> l.contains("Stopped <2> daemons of <2>")), output().toString());
    }

    @Test
    void allExitWaitsForTheNodesThatDoNotAnswerAtTheSameTime() throws IOException
    {
        List<String> nodes = silentNodes(5);

        long taken = millis(() -> FMPJAllExit.stopDaemons(nodes, port, connector(), 5));

        assertTrue(taken < 3000, "took " + taken + " ms");
        assertEquals(5, nodeLines().size());
    }

    @Test
    void allExitNeverTalksToMoreNodesThanTheLimitAtOnce() throws IOException
    {
        List<String> nodes = silentNodes(3);

        long taken = millis(() -> FMPJAllExit.stopDaemons(nodes, port, connector(), 1));

        assertTrue(taken >= 2800, "took " + taken + " ms");
    }

    @Test
    void allExitDoesNotPauseBetweenNodes() throws IOException
    {
        List<String> nodes = new ArrayList<>();

        for(int i = 0; i < 30; i++)
            nodes.add(daemon(11 + i));

        long taken = millis(() -> assertEquals(30, FMPJAllExit.stopDaemons(nodes, port, connector(), 8)));

        // The old command waited 150 ms for each node: 4.5 s
        assertTrue(taken < 3000, "took " + taken + " ms");
    }
}
