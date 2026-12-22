package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Running;
import es.udc.gac.fastmpj.it.harness.Signals;
import es.udc.gac.fastmpj.it.harness.TestApps;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What happens to a job when its client or its daemon is lost. The two ways of being lost are tried: the process
 * dies (the kernel closes its connections and the other end finds out at once) and the process, or the machine, stops
 * answering (nothing is sent and only a heartbeat can tell; SIGSTOP does exactly that).
 *
 * <p>The heartbeat is every second, so 3 s of silence lose the other end.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonLossIT
{
    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static Path hostfile;

    int port;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
        fastmpj.setProperty("fmpjBootstrap", "manual");
        fastmpj.setProperty("fmpjHeartbeatInterval", "1");
        fastmpj.setProperty("fmpjDaemonTimeout", "3");
        hostfile = fastmpj.writeHostfile("localhost");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @BeforeEach
    void startDaemon() throws IOException
    {
        // The logs of the previous test must not answer the questions of this one
        for(String name : FastMpjHome.files(fastmpj.logsDir()))
            Files.delete(fastmpj.logsDir().resolve(name));

        port = Ports.free();
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));
        fastmpj.setProperty("fmpjLogLevel", "warn");
        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan().contains("fmpjd running on port")), "the daemon did not start on port " + port);
    }

    @AfterEach
    void killLeftovers()
    {
        // A stopped process cannot be killed with a signal that it has not been able to receive yet
        ProcessHandle.allProcesses().filter(p -> p.info().commandLine().map(c -> c.contains(fastmpj.path().toString())).orElse(false))
                .forEach(Signals::resume);
        fastmpj.killAll();
    }

    private Result scan()
    {
        return fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(port));
    }

    private Running startJob(String... appArgs)
    {
        List<String> args = new ArrayList<>(List.of("-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport",
                String.valueOf(Ports.freeRange(2)), "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE));
        args.addAll(List.of(appArgs));

        Running client = fastmpj.start("fmpjexec", args.toArray(new String[0]));
        assertTrue(client.awaitOutput("start 1", Duration.ofSeconds(30)) && client.awaitOutput("start 0", Duration.ofSeconds(5)),
                "the job did not start\n" + client.output());
        return client;
    }

    /** The text of every log that the commands of the copy wrote. */
    private String logs() throws IOException
    {
        StringBuilder text = new StringBuilder();

        for(String name : FastMpjHome.files(fastmpj.logsDir()))
            text.append(Files.readString(fastmpj.logsDir().resolve(name))).append('\n');

        return text.toString();
    }

    @Test
    void aJobThatStaysQuietForLongerThanTheLimitIsNotLost()
    {
        // 8 s without a line of output is more than twice the 3 s that lose a connection: the heartbeats keep it alive
        Running client = startJob("sleep", "8");

        Result result = client.await(Duration.ofSeconds(60));

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(2, result.count("end "), result.toString());
    }

    @Test
    void ranksDoNotOutliveAClientThatStoppedAnswering()
    {
        Running client = startJob("sleep", "60");

        // The client is not dead: it keeps its connection and says nothing, as if its machine had lost the network
        fastmpj.clients().forEach(Signals::stop);

        assertTrue(Wait.until(Duration.ofSeconds(12), () -> fastmpj.ranks().isEmpty()),
                "the ranks of a job whose client stopped answering are still running 12 s later (the limit is 3 s)\n" + client.output());
    }

    @Test
    void theDaemonSaysInItsLogWhyItCancelledTheJobOfAClientThatDied() throws IOException
    {
        startJob("sleep", "60");

        fastmpj.clients().forEach(ProcessHandle::destroyForcibly);

        assertTrue(Wait.until(Duration.ofSeconds(12), () -> fastmpj.ranks().isEmpty()), "the ranks are still running after the client died");
        assertTrue(Wait.until(Duration.ofSeconds(5), () ->
        {
            try
            {
                return logs().contains("Client lost, job cancelled: job=");
            }
            catch(IOException e)
            {
                return false;
            }
        }), "the log of the daemon does not say why the job was cancelled\n" + logs());
    }

    @Test
    void aClientThatIsStoppedOnPurposeIsNotReportedAsLost() throws IOException, InterruptedException
    {
        startJob("sleep", "60");

        // SIGTERM is what the client gets from a Ctrl-C or from a scheduler that cancels the job: it asks for its job to be cancelled
        fastmpj.clients().forEach(ProcessHandle::destroy);

        assertTrue(Wait.until(Duration.ofSeconds(12), () -> fastmpj.ranks().isEmpty()), "the ranks are still running after the client was told to stop");
        // The daemon has had time to write what it thinks of the end of the connection
        Thread.sleep(1500);
        assertFalse(logs().contains("Client lost"), "a client that asked to stop was reported as lost\n" + logs());
    }

    @Test
    void theClientEndsWithAnErrorWhenItsDaemonDies()
    {
        Running client = startJob("sleep", "60");

        fastmpj.daemons().forEach(ProcessHandle::destroyForcibly);

        Result result = client.await(Duration.ofSeconds(15));

        assertFalse(result.timedOut(), "the client is still waiting 15 s after its daemon died\n" + result);
        assertEquals(1, result.exitCode(), "a job whose daemon died must not end as if it had succeeded\n" + result);
        assertTrue(result.contains("Job aborted: lost the connection to the daemon on host localhost"), result.toString());
    }

    @Test
    void theClientEndsWithAnErrorWhenItsDaemonStopsAnswering()
    {
        Running client = startJob("sleep", "60");

        fastmpj.daemons().forEach(Signals::stop);

        Result result = client.await(Duration.ofSeconds(15));

        assertFalse(result.timedOut(), "the client is still waiting 15 s after its daemon stopped answering (the limit is 3 s)\n" + result);
        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("Job aborted: lost the connection to the daemon on host localhost"), result.toString());
        assertTrue(result.contains("no data for 3 s"), "the message has to say how long the daemon was silent\n" + result);
    }

    @Test
    void aDaemonThatWasKilledBetweenJobsIsReportedByTheNextJob()
    {
        fastmpj.daemons().forEach(ProcessHandle::destroyForcibly);
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()));

        Result result = fastmpj.run(Duration.ofSeconds(60), "fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE, "quick");

        assertFalse(result.timedOut(), result.toString());
        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("localhost"), "the message has to name the machine\n" + result);
        assertEquals(0, result.count("quick "), result.toString());
    }

    /** The client records where each rank ended, in the order in which the news arrived, with the time the daemon measured. */
    @Test
    void theClientLogsTheEndOfEachRankInTheOrderInWhichItArrived() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "info");

        Result result = startJob("sleep", "1").await(Duration.ofSeconds(60));
        assertEquals(0, result.exitCode(), result.toString());

        assertTrue(Wait.until(Duration.ofSeconds(5), () ->
        {
            try
            {
                return logs().lines().filter(l -> l.contains("Rank exited:") && l.contains("arrival=")).count() == 2;
            }
            catch(IOException e)
            {
                return false;
            }
        }), "the log should have one record per rank that ended\n" + logs());

        List<String> lines = logs().lines().filter(l -> l.contains("Rank exited:") && l.contains("arrival=")).collect(Collectors.toList());

        assertTrue(lines.stream().allMatch(l -> l.contains("exitCode=0") && l.contains("elapsedMs=")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.contains("arrival=1")) && lines.stream().anyMatch(l -> l.contains("arrival=2")), lines.toString());
    }
}
