package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.allocation.Allocation;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationFillupStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.ShellDaemon;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ServerHandshake;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJob;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A job as the client sees it, against real daemons whose ranks are shell scripts and against daemons that fail in the ways that a network can. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class DaemonJobTest
{
    private static final int HEARTBEAT = 200;

    private final List<ShellDaemon> daemons = new CopyOnWriteArrayList<>();
    private final List<AutoCloseable> toClose = new CopyOnWriteArrayList<>();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeAll
    static void needsSh()
    {
        assumeTrue(!FMPJRuntimeUtil.OS_NAME.toLowerCase().contains("windows"), "the ranks of the tests are started with sh");
    }

    @AfterEach
    void stop() throws Exception
    {
        for(ShellDaemon daemon : daemons)
            daemon.close();

        for(AutoCloseable closeable : toClose)
            closeable.close();
    }

    private ShellDaemon daemon(String bind, int port)
    {
        ShellDaemon daemon = new ShellDaemon(bind, port, HEARTBEAT);
        daemons.add(daemon);
        return daemon;
    }

    private static DaemonConnector connector()
    {
        return new DaemonConnector(ShellDaemon.SECRET, 1000, HEARTBEAT);
    }

    private static JobSpec job(String script, int nprocs)
    {
        return JobSpec.builder().className(script).device("niodev").nprocs(nprocs).wdir("/tmp").build();
    }

    private static Allocation allocation(int nprocs, String... hosts)
    {
        List<FMPJMachine> machines = new ArrayList<>();

        for(String host : hosts)
            machines.add(new FMPJMachine(host, (nprocs + hosts.length - 1) / hosts.length));

        return new FMPJAllocationFillupStrategy().allocate(nprocs, machines);
    }

    private DaemonJob daemonJob(int port, JobSpec spec, Allocation allocation)
    {
        return new DaemonJob(connector(), port, 32, spec, allocation, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String output()
    {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String errors()
    {
        return err.toString(StandardCharsets.UTF_8);
    }

    /** Something that listens and does what the test says to every connection it gets. */
    private int fake(java.util.function.Consumer<Socket> behavior) throws IOException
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
                    behavior.accept(connection);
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

    /** A daemon that completes the handshake and reads the order to start a job, so that what it does next is what the test says. */
    private int daemonThatThen(FakeStep step) throws IOException
    {
        return fake(connection ->
        {
            try
            {
                FrameReader in = new FrameReader(connection.getInputStream());
                FrameWriter writer = new FrameWriter(connection.getOutputStream());
                new ServerHandshake(ShellDaemon.SECRET, "test").perform(in, writer);
                in.next();
                step.run(connection, writer, in);
            }
            catch(IOException e)
            {
                // the client went away
            }
        });
    }

    private interface FakeStep
    {
        void run(Socket connection, FrameWriter writer, FrameReader in) throws IOException;
    }

    // ---- The ways that a job ends

    @Test
    void aJobThatSucceedsPrintsTheOutputOfItsRanksAndEndsWithZero() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);

        int exit = daemonJob(daemon.port(), job("echo hello $1; echo again $1", 2), allocation(2, "127.0.0.1")).run();

        assertEquals(0, exit, errors());
        assertEquals(List.of("again 0", "again 1", "hello 0", "hello 1"), output().lines().sorted().collect(Collectors.toList()));
        assertEquals("", errors());
    }

    @Test
    void aRankThatFailsEndsTheJobWithItsCodeTheOthersAreKilledAndOneLineSaysWhy() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);

        int exit = daemonJob(daemon.port(), job("if [ $1 = 1 ]; then echo failing; exit 3; fi; exec sleep 30", 2), allocation(2, "127.0.0.1")).run();

        assertEquals(3, exit);
        assertEquals("Job aborted: rank 1 on host 127.0.0.1 exited with code 3; terminating the remaining 1 processes\n", errors().replace("\r", ""));
        assertTrue(output().contains("failing"), output());
        assertTrue(ShellDaemon.until(5000, daemon::allDead), "the other rank was not killed");
    }

    @Test
    void theOutputOfARankComesBeforeTheMessageOfTheAbort() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        ByteArrayOutputStream both = new ByteArrayOutputStream();
        DaemonJob job = new DaemonJob(connector(), daemon.port(), 32, job("echo last words; exit 4", 1), allocation(1, "127.0.0.1"),
                new PrintStream(both, true, StandardCharsets.UTF_8), new PrintStream(both, true, StandardCharsets.UTF_8));

        job.run();

        String text = both.toString(StandardCharsets.UTF_8);
        assertTrue(text.indexOf("last words") < text.indexOf("Job aborted"), text);
    }

    @Test
    void aFailureOnTheSecondDaemonCancelsTheJobOfTheFirstAndTheRunWaitsUntilItsRanksAreDead() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        ShellDaemon second = daemon("127.0.0.2", first.port());

        int exit = daemonJob(first.port(), job("if [ $1 = 1 ]; then exit 5; fi; exec sleep 30", 2), allocation(2, "127.0.0.1", "127.0.0.2")).run();

        assertEquals(5, exit);
        assertTrue(errors().contains("Job aborted: rank 1 on host 127.0.0.2 exited with code 5"), errors());
        assertTrue(first.allDead(), "the ranks of the first daemon were not dead when the run ended");
    }

    @Test
    void theFirstFailureToArriveDecidesTheCode() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        ShellDaemon second = daemon("127.0.0.2", first.port());

        // Rank 1 (first daemon) fails with 5 at once; rank 2 (second daemon) would fail with 6 later
        int exit = daemonJob(first.port(), job("if [ $1 = 1 ]; then exit 5; fi; if [ $1 = 2 ]; then sleep 2; exit 6; fi; exec sleep 30", 3),
                allocation(3, "127.0.0.1", "127.0.0.2")).run();

        assertEquals(5, exit);
        assertEquals(1, errors().lines().filter(l -> l.startsWith("Job aborted")).count(), errors());
    }

    @Test
    void aJobThatTheDaemonKillsFromOutsideEndsWithTheCodeOfTheKill() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        DaemonJob job = daemonJob(daemon.port(), job("exec sleep 30", 1), allocation(1, "127.0.0.1"));
        java.util.concurrent.CompletableFuture<Integer> result = java.util.concurrent.CompletableFuture.supplyAsync(job::run);
        assertTrue(ShellDaemon.until(5000, () -> daemon.processes().size() == 1));

        try(es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonClient admin = connector().connect("127.0.0.1", daemon.port()))
        {
            assertEquals(1, admin.kill(0));
        }

        assertEquals(143, result.get(10, TimeUnit.SECONDS));
    }

    @Test
    void aQuietJobLongerThanTheLimitOfSilenceIsNotLost() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);

        // The limit is 600 ms and the job is silent for 2 s: only the heartbeats of the two ends keep the connection
        int exit = daemonJob(daemon.port(), job("sleep 2; echo end $1", 1), allocation(1, "127.0.0.1")).run();

        assertEquals(0, exit, errors());
        assertEquals("end 0\n", output().replace("\r", ""));
    }

    @Test
    void theTagIsInTheOutputWhenTheJobAsksForIt() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        JobSpec spec = JobSpec.builder().className("echo one").device("niodev").nprocs(1).tagOutput(true).wdir("/tmp").build();

        daemonJob(daemon.port(), spec, allocation(1, "127.0.0.1")).run();

        assertEquals("[0]one\n", output().replace("\r", ""));
    }

    @Test
    void aLotOfOutputIsPrintedCompletely() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);

        daemonJob(daemon.port(), job("i=0; while [ $i -lt 20000 ]; do echo line $1 $i; i=$((i+1)); done", 2), allocation(2, "127.0.0.1")).run();

        assertEquals(20000, output().lines().filter(l -> l.startsWith("line 0 ")).count());
        assertEquals(20000, output().lines().filter(l -> l.startsWith("line 1 ")).count());
    }

    // ---- The ways that a daemon can fail

    @Test
    void aDaemonThatClosesTheConnectionInTheMiddleOfAJobEndsItWithAnErrorAndAMessage() throws Exception
    {
        int port = daemonThatThen((connection, writer, in) ->
        {
            writer.jobAccepted(1);
            writer.flush();
            connection.close();
        });

        int exit = daemonJob(port, job("true", 1), allocation(1, "127.0.0.1")).run();

        assertEquals(1, exit);
        assertTrue(errors().contains("Job aborted: lost the connection to the daemon on host 127.0.0.1"), errors());
    }

    @Test
    void theLossOfADaemonIsNeverMissedWhateverTheOrderOfTheThreads() throws Exception
    {
        // A session was marked as done before its last news was handed over, so a run that looked in between ended without it: rare, hence the loop
        for(int i = 0; i < 300; i++)
        {
            out.reset();
            err.reset();
            int port = daemonThatThen((connection, writer, in) ->
            {
                writer.jobAccepted(1);
                writer.flush();
                connection.close();
            });

            int exit = daemonJob(port, job("true", 1), allocation(1, "127.0.0.1")).run();

            assertEquals(1, exit);
            assertTrue(errors().contains("Job aborted: lost the connection to the daemon on host 127.0.0.1"), "run " + i + ": " + errors());
        }
    }

    @Test
    void aRefusalIsNeverMissedWhateverTheOrderOfTheThreads() throws Exception
    {
        for(int i = 0; i < 300; i++)
        {
            out.reset();
            err.reset();
            int port = daemonThatThen((connection, writer, in) ->
            {
                writer.error(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode.UNSUPPORTED, "no thanks");
                writer.flush();
            });

            int exit = daemonJob(port, job("true", 1), allocation(1, "127.0.0.1")).run();

            assertEquals(1, exit);
            assertTrue(errors().contains("refused the job: no thanks"), "run " + i + ": " + errors());
        }
    }

    @Test
    void aDaemonThatStopsAnsweringIsGivenUpAfterTheLimitOfSilence() throws Exception
    {
        int port = daemonThatThen((connection, writer, in) ->
        {
            writer.jobAccepted(1);
            writer.flush();

            // Not a byte more, and the connection stays open: what a machine that crashed looks like
            try
            {
                Thread.sleep(30_000);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        long begin = System.nanoTime();

        int exit = daemonJob(port, job("true", 1), allocation(1, "127.0.0.1")).run();
        long ms = (System.nanoTime() - begin) / 1_000_000;

        assertEquals(1, exit);
        assertTrue(errors().contains("Job aborted: lost the connection to the daemon on host 127.0.0.1 (no data for "), errors());
        assertTrue(ms >= 500 && ms < 5000, "the daemon was given up after " + ms + " ms, the limit is 600 ms");
    }

    @Test
    void aDaemonThatRefusesTheJobIsReportedWithItsMessage() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        JobSpec smdev = JobSpec.builder().className("true").device("smdev").nprocs(1).wdir("/tmp").build();

        int exit = daemonJob(daemon.port(), smdev, allocation(1, "127.0.0.1")).run();

        assertEquals(1, exit);
        assertTrue(errors().contains("Job aborted: the daemon on host 127.0.0.1 refused the job: smdev runs on the machine where the job is launched"), errors());
    }

    @Test
    void ifTheSecondDaemonCannotBeReachedTheJobOfTheFirstIsCancelledAndTheMessageNamesTheMachine() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        // 127.0.0.2 has nobody on that port
        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class,
                () -> daemonJob(first.port(), job("exec sleep 30", 2), allocation(2, "127.0.0.1", "127.0.0.2")).run());

        assertTrue(e.getMessage().contains("Cannot connect to the daemon at machine <127.0.0.2> and port <" + first.port() + ">"), e.getMessage());
        assertTrue(ShellDaemon.until(5000, first::allDead), "the rank that was already started was left running");
    }

    @Test
    void aDaemonWithAnotherSecretIsNamedAsTheCause() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        DaemonJob job = new DaemonJob(new DaemonConnector(new byte[Protocol.SECRET_LENGTH], 1000, HEARTBEAT), daemon.port(), 32, job("true", 1), allocation(1, "127.0.0.1"),
                new PrintStream(out, true), new PrintStream(err, true));

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, job::run);

        assertTrue(e.getMessage().contains("secret"), e.getMessage());
        assertTrue(daemon.processes().isEmpty());
    }

    // ---- Starting the job on the daemons of many nodes

    /** Something that listens on a loopback address of its own, with the port that all the nodes share. */
    private void fakeAt(String address, int port, java.util.function.Consumer<Socket> behavior) throws IOException
    {
        ServerSocket socket = new ServerSocket(port, 10, java.net.InetAddress.getByName(address));
        toClose.add(socket);
        Thread thread = new Thread(() ->
        {
            while(!socket.isClosed())
            {
                try
                {
                    Socket connection = socket.accept();
                    toClose.add(connection);
                    behavior.accept(connection);
                }
                catch(IOException e)
                {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private static int freePort() throws IOException
    {
        try(ServerSocket probe = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.2")))
        {
            return probe.getLocalPort();
        }
    }

    /**
     * A daemon that does not answer until all the nodes of the job are connecting to theirs, which can only happen if the command
     * opens them at the same time. Then it takes the job, reports its rank done and finishes.
     */
    private void daemonThatWaitsForTheOthers(String address, int port, java.util.concurrent.CyclicBarrier together) throws IOException
    {
        fakeAt(address, port, connection ->
        {
            try
            {
                together.await(3, java.util.concurrent.TimeUnit.SECONDS);
                FrameReader in = new FrameReader(connection.getInputStream());
                FrameWriter writer = new FrameWriter(connection.getOutputStream());
                new ServerHandshake(ShellDaemon.SECRET, "test").perform(in, writer);
                in.next();
                StartJob order = StartJobCodec.decode(in.payload());
                writer.jobAccepted(1);

                for(int rank : order.ranks())
                    writer.rankExited(rank, 0, 1);

                writer.send(FrameType.JOB_FINISHED);
                writer.flush();
            }
            catch(Exception e)
            {
                try
                {
                    connection.close();
                }
                catch(IOException closing)
                {
                    // gone already
                }
            }
        });
    }

    private static String[] addresses(int count)
    {
        String[] addresses = new String[count];

        for(int i = 0; i < count; i++)
            addresses[i] = "127.0.0." + (i + 11);

        return addresses;
    }

    @Test
    void theJobIsStartedOnTheDaemonsOfAllTheNodesAtTheSameTime() throws Exception
    {
        String[] nodes = addresses(6);
        int port = freePort();
        java.util.concurrent.CyclicBarrier together = new java.util.concurrent.CyclicBarrier(nodes.length);

        for(String node : nodes)
            daemonThatWaitsForTheOthers(node, port, together);

        int exit = daemonJob(port, job("true", nodes.length), allocation(nodes.length, nodes)).run();

        assertEquals(0, exit, errors());
    }

    @Test
    void theNumberOfNodesOpenedAtOnceIsTheLimit() throws Exception
    {
        String[] nodes = addresses(2);
        int port = freePort();
        java.util.concurrent.CyclicBarrier together = new java.util.concurrent.CyclicBarrier(nodes.length);

        for(String node : nodes)
            daemonThatWaitsForTheOthers(node, port, together);

        // With a limit of one the second node is not opened until the first is: the first waits for it in vain
        DaemonJob job = new DaemonJob(connector(), port, 1, job("true", nodes.length), allocation(nodes.length, nodes), new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, job::run);

        assertTrue(e.getMessage().contains("Cannot connect to the daemon at machine <" + nodes[0] + ">"), e.getMessage());
    }

    @Test
    void aNodeThatFailsToOpenCancelsTheJobOfTheOnesThatWereOpenedAfterItToo() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        int port = first.port();
        // The second node accepts and then closes without a word, but only after the third has had the time to take the job
        fakeAt("127.0.0.2", port, connection ->
        {
            try
            {
                Thread.sleep(500);
                connection.close();
            }
            catch(IOException | InterruptedException e)
            {
                // the test ended
            }
        });
        // Its daemon gives up a silent client after fifteen seconds: only the command can have cancelled the job within the five that are waited for
        ShellDaemon third = new ShellDaemon("127.0.0.3", port, 5000);
        daemons.add(third);

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class,
                () -> daemonJob(port, job("exec sleep 30", 3), allocation(3, "127.0.0.1", "127.0.0.2", "127.0.0.3")).run());

        assertTrue(e.getMessage().contains("Cannot connect to the daemon at machine <127.0.0.2> and port <" + port + ">"), e.getMessage());
        assertTrue(ShellDaemon.until(5000, third::allDead), "the rank that the third node had started was left running");
        assertTrue(ShellDaemon.until(5000, first::allDead), "the rank that the first node had started was left running");
        assertEquals(1, third.processes().size(), "the third node had taken the job before the second failed");
    }

    @Test
    void aNodeThatIsConnectedAfterTheJobWasGivenUpIsNotGivenItsOrder() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        int port = first.port();
        // The second node fails soon; the third is slow to complete the handshake, so its connection is made after the job has been given up
        fakeAt("127.0.0.2", port, connection ->
        {
            try
            {
                Thread.sleep(100);
                connection.close();
            }
            catch(IOException | InterruptedException e)
            {
                // the test ended
            }
        });
        java.util.concurrent.atomic.AtomicBoolean orderReceived = new java.util.concurrent.atomic.AtomicBoolean();
        fakeAt("127.0.0.3", port, connection ->
        {
            try
            {
                Thread.sleep(700);
                FrameReader in = new FrameReader(connection.getInputStream());
                FrameWriter writer = new FrameWriter(connection.getOutputStream());
                new ServerHandshake(ShellDaemon.SECRET, "test").perform(in, writer);
                in.next();
                orderReceived.set(true);
            }
            catch(IOException | InterruptedException e)
            {
                // the client went away
            }
        });

        assertThrows(FMPJRuntimeException.class, () -> daemonJob(port, job("exec sleep 30", 3), allocation(3, "127.0.0.1", "127.0.0.2", "127.0.0.3")).run());

        Thread.sleep(1500);
        assertFalse(orderReceived.get(), "the third daemon was given the order of a job that had been given up");
    }

    @Test
    void ofSeveralNodesThatFailTheFirstInTheListIsTheOneThatIsReported() throws Exception
    {
        ShellDaemon first = daemon("127.0.0.1", 0);
        int port = first.port();
        // 127.0.0.2 answers with the connection refused at once; 127.0.0.3 closes after a while: the one reported is the first of the list
        fakeAt("127.0.0.3", port, connection ->
        {
            try
            {
                connection.close();
            }
            catch(IOException e)
            {
                // gone
            }
        });

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class,
                () -> daemonJob(port, job("exec sleep 30", 3), allocation(3, "127.0.0.1", "127.0.0.2", "127.0.0.3")).run());

        assertTrue(e.getMessage().contains("machine <127.0.0.2>"), e.getMessage());
        assertTrue(ShellDaemon.until(5000, first::allDead));
    }

    // ---- Stopping a job from the client

    @Test
    void cancellingAJobKillsItsRanksAndEndsTheRunWithoutCallingItALostClient() throws Exception
    {
        ShellDaemon daemon = daemon("127.0.0.1", 0);
        DaemonJob job = daemonJob(daemon.port(), job("exec sleep 30", 2), allocation(2, "127.0.0.1"));
        java.util.concurrent.CompletableFuture<Integer> result = java.util.concurrent.CompletableFuture.supplyAsync(job::run);
        assertTrue(ShellDaemon.until(5000, () -> daemon.processes().size() == 2));

        job.cancelAndWait(5000);

        assertTrue(ShellDaemon.until(5000, daemon::allDead), "the ranks were not killed");
        assertTrue(result.get(10, TimeUnit.SECONDS) != 0, "a cancelled job does not end as if it had succeeded");
        assertFalse(errors().contains("lost the connection"), errors());
    }
}
