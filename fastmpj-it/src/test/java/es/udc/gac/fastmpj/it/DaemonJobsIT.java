package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Running;
import es.udc.gac.fastmpj.it.harness.TestApps;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The identity of a job and jobs that run on more than one daemon. Two daemons on one machine are possible because
 * every loopback address is local and a daemon can be bound to one of them ({@code fmpjDaemonBind}): 127.0.0.1 and
 * 127.0.0.2 are two "machines" with the same port, each with its own installation, which is what a cluster looks like to
 * the client.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonJobsIT
{
    private static final Pattern JOB_LINE = Pattern.compile("^\\s+job (\\d+): ranks (\\d+)-(\\d+), started \\S+, client \\S+\\s*$", Pattern.MULTILINE);

    @TempDir
    static Path tmp;

    static FastMpjHome client;
    static FastMpjHome nodeA;
    static FastMpjHome nodeB;
    static Path oneMachine;
    static Path twoMachines;

    int port;

    @BeforeAll
    static void extract()
    {
        client = FastMpjHome.extract(tmp, "client");
        client.setProperty("fmpjBootstrap", "manual");
        client.setProperty("fmpjDaemonTimeout", "3");
        client.setProperty("fmpjHeartbeatInterval", "1");
        oneMachine = client.writeHostfile("127.0.0.1");
        twoMachines = client.writeHostfile("127.0.0.1", "127.0.0.2");

        nodeA = node("node-a");
        nodeB = node("node-b");
    }

    /** An installation that is a node: it shares the secret of the client, as the nodes of a cluster share the home of the user. */
    private static FastMpjHome node(String name)
    {
        FastMpjHome node = FastMpjHome.extract(tmp, name);
        node.setProperty("fmpjSecretFile", client.secretFile().toString());
        node.setProperty("fmpjHeartbeatInterval", "1");
        return node;
    }

    @AfterAll
    static void cleanUp()
    {
        client.close();
        nodeA.close();
        nodeB.close();
    }

    @AfterEach
    void killLeftovers()
    {
        client.killAll();
        nodeA.killAll();
        nodeB.killAll();
    }

    private void startDaemon(FastMpjHome node, String address)
    {
        node.setProperty("fmpjDaemonPort", String.valueOf(port));
        node.setProperty("fmpjDaemonBind", address);
        node.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(address).contains("fmpjd running on port")),
                "the daemon of " + address + " did not start on port " + port);
        // Without the bind the second daemon finds the port taken, and the first one answers for both addresses
        assertTrue(Wait.until(Duration.ofSeconds(5), () -> node.daemons().size() == 1), "the daemon of " + address + " is not running: " + node.path());
    }

    private Result scan(String address)
    {
        return client.run(Duration.ofSeconds(20), "fmpjdscan", "-host", address, "-port", String.valueOf(port));
    }

    private void startOneDaemon()
    {
        port = Ports.free();
        client.setProperty("fmpjDaemonPort", String.valueOf(port));
        startDaemon(nodeA, "127.0.0.1");
    }

    private void startTwoDaemons()
    {
        port = Ports.free();
        client.setProperty("fmpjDaemonPort", String.valueOf(port));
        startDaemon(nodeA, "127.0.0.1");
        startDaemon(nodeB, "127.0.0.2");
    }

    private Running startJob(Path hostfile, int np, int perNode, String... appArgs)
    {
        List<String> args = new ArrayList<>(List.of("-np", String.valueOf(np), "-npernode", String.valueOf(perNode), "-hostfile", hostfile.toString(),
                "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(np)), "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE));
        args.addAll(List.of(appArgs));

        return client.start("fmpjexec", args.toArray(new String[0]));
    }

    private Result trace(Path hostfile)
    {
        return client.run(Duration.ofSeconds(30), "fmpjdtrace", "-hostfile", hostfile.toString(), "-port", String.valueOf(port));
    }

    private static List<long[]> jobs(Result trace)
    {
        List<long[]> found = new ArrayList<>();
        Matcher m = JOB_LINE.matcher(trace.output());

        while(m.find())
            found.add(new long[] {Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))});

        return found;
    }

    private void waitForRanks(Running job, int ranks)
    {
        for(int rank = 0; rank < ranks; rank++)
            assertTrue(job.awaitOutput("start " + rank, Duration.ofSeconds(30)), "the job did not start\n" + job.output());
    }

    @Test
    void traceListsTheJobsThatAreRunningWithTheirIds()
    {
        startOneDaemon();

        Running first = startJob(oneMachine, 2, 2, "sleep", "20");
        waitForRanks(first, 2);
        Running second = startJob(oneMachine, 2, 2, "sleep", "20");
        waitForRanks(second, 2);

        Result result = trace(oneMachine);
        List<long[]> jobs = jobs(result);

        assertTrue(result.contains("fmpjd running on port " + port), result.toString());
        assertEquals(2, jobs.size(), "fmpjdtrace should list the two jobs under the daemon\n" + result);
        assertEquals(1, jobs.get(0)[0], "the ids start at 1 in every daemon\n" + result);
        assertEquals(2, jobs.get(1)[0], result.toString());
        assertEquals(0, jobs.get(0)[1]);
        assertEquals(1, jobs.get(0)[2]);

        first.kill();
        second.kill();
    }

    @Test
    void traceDoesNotListAJobThatHasEnded()
    {
        startOneDaemon();

        Result job = startJob(oneMachine, 2, 2, "quick").await(Duration.ofSeconds(60));
        assertEquals(0, job.exitCode(), job.toString());

        Result result = trace(oneMachine);

        assertTrue(result.contains("fmpjd running on port " + port), result.toString());
        assertEquals(0, jobs(result).size(), result.toString());
    }

    @Test
    void killJobsWithAJobIdKillsThatJobAndNoOther()
    {
        startOneDaemon();

        Running doomed = startJob(oneMachine, 2, 2, "sleep", "60");
        waitForRanks(doomed, 2);
        Running other = startJob(oneMachine, 2, 2, "sleep", "8");
        waitForRanks(other, 2);

        List<long[]> running = jobs(trace(oneMachine));
        assertFalse(running.isEmpty(), "fmpjdtrace does not list the jobs, so the id of the one to kill is unknown");
        long id = running.get(0)[0];
        Result kill = client.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", oneMachine.toString(), "-port", String.valueOf(port), "-job", String.valueOf(id));

        assertEquals(0, kill.exitCode(), kill.toString());

        Result ended = doomed.await(Duration.ofSeconds(20));
        assertFalse(ended.timedOut(), "the client of the killed job is still waiting\n" + ended);
        assertEquals(143, ended.exitCode(), ended.toString());

        Result survivor = other.await(Duration.ofSeconds(60));
        assertEquals(0, survivor.exitCode(), "the job that was not named was killed too\n" + survivor);
        assertEquals(2, survivor.count("end "), survivor.toString());
    }

    @Test
    void killJobsWithAnIdThatDoesNotExistSaysSo()
    {
        startOneDaemon();

        Result kill = client.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", oneMachine.toString(), "-port", String.valueOf(port), "-job", "999");

        assertEquals(1, kill.exitCode(), kill.toString());
        assertTrue(kill.contains("999") && kill.contains("no job"), kill.toString());
    }

    @Test
    void killJobsWithAnIdThatIsNotANumberIsAUsageError()
    {
        Result kill = client.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", oneMachine.toString(), "-job", "x");

        assertEquals(2, kill.exitCode(), kill.toString());
        assertTrue(kill.contains("'x'"), "the message has to show the value that is not a number\n" + kill);
    }

    @Test
    void aDaemonBoundToAnAddressDoesNotListenOnTheOthers() throws IOException
    {
        startOneDaemon();

        try(Socket other = new Socket())
        {
            assertThrows(ConnectException.class, () -> other.connect(new InetSocketAddress("127.0.0.2", port), 3000),
                    "the daemon bound to 127.0.0.1 also listens on 127.0.0.2");
        }
    }

    @Test
    void aJobRunsOnTwoDaemonsEachWithItsOwnInstallation()
    {
        startTwoDaemons();

        Result result = startJob(twoMachines, 2, 1, "where").await(Duration.ofSeconds(60));

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(1, result.count("where 0 home=<" + nodeA.path() + ">"), result.toString());
        assertEquals(1, result.count("where 1 home=<" + nodeB.path() + ">"), result.toString());
    }

    @Test
    void aFailureOnTheSecondDaemonEndsTheJobWithItsCodeAndKillsTheRankOfTheFirst()
    {
        startTwoDaemons();

        Result result = startJob(twoMachines, 2, 1, "exit", "3").await(Duration.ofSeconds(60));

        assertFalse(result.timedOut(), result.toString());
        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains("Job aborted: rank 1 on host 127.0.0.2 exited with code 3"), result.toString());
        assertFalse(result.contains("survived"), "the rank of the first daemon was not killed\n" + result);
        assertTrue(result.elapsed().toSeconds() < 15, "the rank of the first daemon was killed after " + result.elapsed());
    }

    @Test
    void theFirstFailureThatArrivesDecidesTheExitCode()
    {
        startTwoDaemons();

        // Two ranks on each daemon: rank 1 (first daemon) exits with 5 at once, rank 2 (second daemon) would exit with 6 three seconds later
        Result result = startJob(twoMachines, 4, 2, "first").await(Duration.ofSeconds(60));

        assertFalse(result.timedOut(), result.toString());
        assertEquals(5, result.exitCode(), result.toString());
        assertEquals(1, result.count("Job aborted"), "one message of abort, not one per failed rank\n" + result);
    }

    @Test
    void ifOneDaemonDiesTheClientCancelsTheJobOnTheOther()
    {
        startTwoDaemons();

        Running job = startJob(twoMachines, 2, 1, "sleep", "60");
        waitForRanks(job, 2);

        nodeB.daemons().forEach(ProcessHandle::destroyForcibly);

        Result result = job.await(Duration.ofSeconds(15));

        assertFalse(result.timedOut(), result.toString());
        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("Job aborted: lost the connection to the daemon on host 127.0.0.2"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> nodeA.ranks().isEmpty()), "the rank of the daemon that is alive was not cancelled");
    }
}
