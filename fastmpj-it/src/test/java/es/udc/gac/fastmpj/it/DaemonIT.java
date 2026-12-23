package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The daemons ({@code fmpjd}) started by hand (bootstrap method "manual") and the commands that talk to them:
 * {@code fmpjexec} runs a job through them, the {@code fmpjd*} commands manage them.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonIT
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
        hostfile = fastmpj.writeHostfile("localhost");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @AfterEach
    void killLeftovers()
    {
        fastmpj.killAll();
    }

    /** Starts a daemon on a free port, which is also set in the configuration that the commands read. */
    private void startDaemon()
    {
        port = Ports.free();
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));
        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan().contains("fmpjd running on port")),
                "the daemon did not start on port " + port);
    }

    @Test
    void aVariableGivenByNameTakesTheValueOfTheShellThatRunsTheJob()
    {
        startDaemon();

        String[] args = {"-np", "1", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(1)), "-cp",
                TestApps.classes().toString(), "-Decho.env=FMPJ_IT_PROBE", "-env", "FMPJ_IT_PROBE", "-class", TestApps.ECHO};

        // The daemon was started without the variable: only the command has it
        Result result = fastmpj.startIn(tmp, Map.of("FMPJ_IT_PROBE", "from=the shell"), "fmpjexec", args).await(Duration.ofSeconds(60));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.output().lines().anyMatch(line -> line.equals("env FMPJ_IT_PROBE=from=the shell")), result.toString());
    }

    private Result scan()
    {
        return fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(port));
    }

    /** Arguments of {@code fmpjexec} for a job on the machines of the hostfile. */
    private String[] job(int np, String app, String... appArgs)
    {
        return job("niodev", np, app, appArgs);
    }

    private String[] job(String device, int np, String app, String... appArgs)
    {
        List<String> args = new ArrayList<>(List.of("-np", String.valueOf(np), "-hostfile", hostfile.toString(), "-dev", device,
                "-dport", String.valueOf(Ports.freeRange(np)), "-cp", TestApps.classes().toString(), "-class", app));
        args.addAll(List.of(appArgs));
        return args.toArray(new String[0]);
    }

    private Running startJob(int np, String... appArgs)
    {
        return fastmpj.start("fmpjexec", job(np, TestApps.PROBE, appArgs));
    }

    private Result runJob(Duration timeout, int np, String... appArgs)
    {
        return startJob(np, appArgs).await(timeout);
    }

    /**
     * As {@code LocalRunIT}: the job ends with the code of the first rank that failed, and the other rank,
     * which would stay for 20 s, is killed by the daemon. With smdev the daemon runs all the ranks in one JVM.
     */
    @ParameterizedTest(name = "{0}: {1} {2} gives exit code {3}")
    @CsvSource({
            "niodev, exit,  3,   3",
            "smdev,  exit,  3,   3",
            "niodev, kill,  0,   137",
            "smdev,  kill,  0,   137",
            "niodev, die,   0,   1",
            "smdev,  die,   0,   1",
            "niodev, abort, 7,   7",
            "smdev,  abort, 7,   7",
            "niodev, abort, 0,   1",
            "smdev,  abort, 0,   1"})
    void aJobThroughTheDaemonEndsWithTheExitCodeOfTheRankThatFailed(String device, String mode, String argument, int expected)
    {
        startDaemon();

        Result result = fastmpj.start("fmpjexec", job(device, 2, TestApps.PROBE, mode, argument)).await(Duration.ofSeconds(30));

        assertFalse(result.timedOut(), "the job did not end\n" + result);
        assertEquals(expected, result.exitCode(), result.toString());
        assertFalse(result.contains("survived"), "the other rank should have been killed\n" + result);
        assertTrue(result.elapsed().compareTo(Duration.ofSeconds(15)) < 0, "the other rank was not killed: " + result.elapsed());
    }

    @Test
    void scanTellsWhetherADaemonIsRunning()
    {
        port = Ports.free();
        assertTrue(scan().contains("fmpjd NOT running on port " + port));

        startDaemon();
        assertTrue(scan().contains("fmpjd running on port " + port));
    }

    @Test
    void scanExitCodeFollowsTheConvention()
    {
        port = Ports.free();
        assertEquals(1, scan().exitCode(), "no daemon");

        startDaemon();
        assertEquals(0, scan().exitCode(), "daemon running");
    }

    @Test
    void jobsRunThroughTheDaemon()
    {
        startDaemon();

        Result result = fastmpj.run(Duration.ofSeconds(60), "fmpjexec", "-np", "4", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(4)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(4, result.count("Hello World from"), result.toString());
        assertEquals(0, result.exitCode(), result.toString());
    }

    /**
     * The daemon builds the command of the ranks with its own installation and its own JAVA_HOME, not with those
     * of the client: the machines of a cluster can have FastMPJ and Java in different places. The wrapper stands for
     * another JDK: it adds a system property that only the JVMs started through it have. Only the devices with one JVM per
     * rank are tried: with smdev the job runs on the machine of the client, whatever the hostfile says.
     */
    @Test
    void theDaemonStartsTheRanksWithItsOwnInstallationAndJava() throws IOException
    {
        String device = "niodev";
        Path jdk = Files.createDirectories(tmp.resolve("other-jdk").resolve("bin"));
        String javaHome = System.getProperty("fastmpj.it.java.home", "");
        Path java = Path.of(javaHome.isBlank() ? System.getProperty("java.home") : javaHome, "bin", "java");
        Path wrapper = jdk.resolve("java");
        Files.writeString(wrapper, "#!/bin/sh\nexec '" + java + "' -Dtest.java.wrapper=yes \"$@\"\n");
        assertTrue(wrapper.toFile().setExecutable(true));

        try(FastMpjHome daemonHome = FastMpjHome.extract(tmp, "daemon-home"))
        {
            port = Ports.free();
            String text = String.valueOf(port);
            fastmpj.setProperty("fmpjDaemonPort", text);
            daemonHome.setProperty("fmpjDaemonPort", text);
            // The secret is the one of the user, which the nodes of a cluster share
            daemonHome.setProperty("fmpjSecretFile", fastmpj.secretFile().toString());
            daemonHome.startIn(tmp, Map.of("JAVA_HOME", jdk.getParent().toString()), "fmpjd");
            assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan().contains("fmpjd running on port")), "the daemon did not start on port " + port);

            Result result = fastmpj.start("fmpjexec", job(device, 2, TestApps.PROBE, "where")).await(Duration.ofSeconds(60));

            assertEquals(2, result.count("where "), result.toString());
            assertEquals(2, result.count("home=<" + daemonHome.path() + ">"), "the ranks got the installation of the client\n" + result);
            assertEquals(2, result.count("wrapper=<yes>"), "the ranks did not run with the JAVA_HOME of the daemon\n" + result);
            assertEquals(0, result.count(fastmpj.path().resolve("lib").toString()), "the class path of the ranks has jars of the client\n" + result);
        }
    }

    @Test
    void jobsAndScansDoNotLeakResourcesInTheDaemon() throws IOException
    {
        assumeTrue(Files.isDirectory(Path.of("/proc/self/fd")), "needs /proc");
        startDaemon();

        long pid = fastmpj.daemons().get(0).pid();
        long before = openFiles(pid);

        for(int i = 0; i < 15; i++)
        {
            Result job = runJob(Duration.ofSeconds(30), 2, "quick");
            assertEquals(2, job.count("quick "), "job " + i + "\n" + job);
        }

        for(int i = 0; i < 10; i++)
            scan();

        // A socket or a file that is never closed used to stay for each job and each scan (61 files after 15+10, 11 at the start)
        long after = openFiles(pid);
        assertTrue(after <= before + 5, "open files of the daemon: " + before + " at the start, " + after + " after 15 jobs and 10 scans");
    }

    @Test
    void jobsCanRunAtTheSameTime()
    {
        startDaemon();

        CompletableFuture<Result> slow = CompletableFuture.supplyAsync(() -> runJob(Duration.ofSeconds(60), 2, "sleep", "6"));
        assertTrue(Wait.until(Duration.ofSeconds(20), () -> fastmpj.ranks().size() == 2), "the first job did not start");

        Result quick = runJob(Duration.ofSeconds(60), 2, "quick");
        Result first = slow.join();

        assertEquals(2, quick.count("quick "), quick.toString());
        assertEquals(2, first.count("end "), "the first job lost its output when the second one finished\n" + first);
    }

    @Test
    void aLongLineGoesThroughTheDaemon()
    {
        startDaemon();

        Result result = runJob(Duration.ofSeconds(60), 2, "longline");

        assertEquals(2, result.count("after-long "), result.toString());
        assertFalse(result.contains("has failed"), result.toString());
    }

    @Test
    void outputWithTheInternalEndMarkerIsShown()
    {
        startDaemon();

        Result result = runJob(Duration.ofSeconds(30), 2, "exittext");

        assertEquals(2, result.count("log: FMPJ_EXIT in the message"), result.toString());
        assertEquals(2, result.count("after "), result.toString());
    }

    /**
     * When the client is told to stop (Ctrl-C), it kills the jobs of the daemons with the {@code -port} of its command, not
     * with the one of the configuration. The ranks are silent, so nothing else tells the daemon that the client has gone.
     */
    @Test
    void theJobsAreKilledThroughTheDaemonOfThePortGivenWhenTheClientIsTerminated()
    {
        port = Ports.free();
        // The port of the configuration is another one, where nothing listens
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(Ports.free()));
        fastmpj.start("fmpjd", "-port", String.valueOf(port));
        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan().contains("fmpjd running on port")), "the daemon did not start on port " + port);

        List<String> args = new ArrayList<>(List.of("-port", String.valueOf(port)));
        args.addAll(List.of(job(2, TestApps.PROBE, "sleep", "60")));
        Running client = fastmpj.start("fmpjexec", args.toArray(new String[0]));
        assertTrue(client.awaitOutput("start 1", Duration.ofSeconds(20)) && client.awaitOutput("start 0", Duration.ofSeconds(5)), "the job did not start\n" + client.output());

        fastmpj.clients().forEach(ProcessHandle::destroy);

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> fastmpj.ranks().isEmpty()), "the ranks are still running after the client was terminated\n" + client.output());
    }

    /** {@code fmpjrun} stops the daemons that it started and no others, so it leaves alone the ones that were running. */
    @Test
    void fmpjrunLeavesRunningTheDaemonsThatWereAlreadyRunning()
    {
        startDaemon();

        Result result = fastmpj.run(Duration.ofSeconds(60), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.count("Hello World from"), result.toString());
        assertEquals(0, result.exitCode(), result.toString());
        assertFalse(result.contains("Stopping"), "fmpjrun stopped a daemon that it did not start\n" + result);
        assertEquals(0, scan().exitCode(), "the daemon was stopped\n" + result);
    }

    @Test
    void killJobsStopsTheRanksWithoutSpinningTheDaemon()
    {
        startDaemon();

        // A rank that has printed half a line and goes on working used to leave the daemon spinning on a CPU core
        startJob(2, "partial", "60");
        assertTrue(Wait.until(Duration.ofSeconds(20), () -> fastmpj.ranks().size() == 2), "the job did not start");

        Result kill = fastmpj.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", hostfile.toString());
        assertTrue(kill.contains("done!"), kill.toString());

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> fastmpj.ranks().isEmpty()), "the ranks are still running after killing the jobs");

        ProcessHandle daemon = fastmpj.daemons().get(0);
        Duration cpu = daemon.info().totalCpuDuration().orElse(Duration.ZERO);
        sleep(Duration.ofSeconds(3));
        Duration busy = daemon.info().totalCpuDuration().orElse(Duration.ZERO).minus(cpu);

        assertTrue(busy.toMillis() < 600, "the idle daemon used " + busy.toMillis() + " ms of CPU in 3 s");
        assertTrue(scan().contains("fmpjd running on port"));
    }

    @Test
    void theClientOfAKilledJobEnds()
    {
        startDaemon();

        Running client = startJob(2, "sleep", "60");
        assertTrue(Wait.until(Duration.ofSeconds(20), () -> fastmpj.ranks().size() == 2), "the job did not start");

        fastmpj.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", hostfile.toString());

        assertFalse(client.await(Duration.ofSeconds(15)).timedOut(), "the client is still waiting 15 s after the job was killed");
    }

    @Test
    void aFailingJobDoesNotKillTheJobsOfOthers()
    {
        startDaemon();

        Running other = startJob(2, "sleep", "10");
        assertTrue(Wait.until(Duration.ofSeconds(20), () -> fastmpj.ranks().size() == 2), "the first job did not start");

        Result failing = runJob(Duration.ofSeconds(60), 2, "fail", "1");
        assertTrue(failing.contains("rank 1 failing"), failing.toString());

        Result result = other.await(Duration.ofSeconds(60));
        assertEquals(2, result.count("end "), "the job of somebody else was killed\n" + result);
    }

    @Test
    void ranksDoNotOutliveAClientThatDied()
    {
        startDaemon();

        Running client = startJob(2, "sleep", "40");

        // The ranks have to be silent afterwards: when one prints, the daemon finds out that nobody listens and kills the job
        assertTrue(client.awaitOutput("start 1", Duration.ofSeconds(20)) && client.awaitOutput("start 0", Duration.ofSeconds(5)), "the job did not start\n" + client.output());

        fastmpj.clients().forEach(ProcessHandle::destroyForcibly);

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> fastmpj.ranks().isEmpty()), "the ranks of a job whose client died are still running");
    }

    @Test
    void theDaemonSaysWhenThePortIsTakenByAnotherProgram() throws IOException
    {
        port = Ports.free();

        // A server that answers nothing: it closes every connection it gets
        try(ServerSocket other = new ServerSocket(port))
        {
            Thread closer = new Thread(() ->
            {
                try
                {
                    while(true)
                        other.accept().close();
                }
                catch(IOException e)
                {
                    // closed by the test
                }
            });
            closer.setDaemon(true);
            closer.start();

            Running daemon = fastmpj.start("fmpjd", "-p", String.valueOf(port));

            assertTrue(daemon.awaitOutput("can not start", Duration.ofSeconds(20)), "no explanation of why the daemon did not start\n" + daemon.output());
            assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "a daemon is running that cannot be listening");
        }
    }

    @Test
    void aSecondDaemonSaysThatOneIsAlreadyRunning()
    {
        startDaemon();

        Running second = fastmpj.start("fmpjd", "-p", String.valueOf(port));

        assertTrue(second.awaitOutput("already running", Duration.ofSeconds(20)), second.output());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().size() == 1), "the second daemon did not end");
    }

    @Test
    void exitStopsTheDaemon()
    {
        startDaemon();

        Result result = fastmpj.run(Duration.ofSeconds(30), "fmpjdexit", "-port", String.valueOf(port));

        assertTrue(result.contains("stopped"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()));
    }

    @Test
    void allExitStopsTheDaemonsOfTheHostfile()
    {
        startDaemon();

        Result result = fastmpj.run(Duration.ofSeconds(30), "fmpjdallexit", "-hostfile", hostfile.toString(), "-port", String.valueOf(port));

        assertTrue(result.contains("Stopped <1> daemons of <1>"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()));
    }

    @Test
    void allExitVisitsOnlyTheFirstMachinesThatNumSays()
    {
        startDaemon();
        Path hosts = fastmpj.writeHostfile("127.0.0.1", "127.0.0.2", "127.0.0.3");

        Result result = fastmpj.run(Duration.ofSeconds(30), "fmpjdallexit", "-hostfile", hosts.toString(), "-port", String.valueOf(port), "-num", "2");

        assertEquals(2, result.count("Stopping fmpjd on port"), result.toString());
        assertTrue(result.contains("daemons of <2>"), result.toString());
    }

    @Test
    void traceAndKillJobsVisitOnlyTheFirstMachinesThatNumSays()
    {
        startDaemon();
        Path hosts = fastmpj.writeHostfile("127.0.0.1", "127.0.0.2", "127.0.0.3");

        Result trace = fastmpj.run(Duration.ofSeconds(30), "fmpjdtrace", "-hostfile", hosts.toString(), "-port", String.valueOf(port), "-num", "2");
        Result kill = fastmpj.run(Duration.ofSeconds(30), "fmpjdkilljobs", "-hostfile", hosts.toString(), "-port", String.valueOf(port), "-num", "2");

        assertEquals(2, trace.count("fmpjd running on port"), trace.toString());
        assertEquals(2, kill.count("fmpjd is killing jobs"), kill.toString());
    }

    @Test
    void traceListsEveryMachine()
    {
        startDaemon();
        Path hosts = fastmpj.writeHostfile("127.0.0.1", "127.0.0.2", "127.0.0.3");

        Result result = fastmpj.run(Duration.ofSeconds(60), "fmpjdtrace", "-hostfile", hosts.toString(), "-port", String.valueOf(port));

        assertEquals(3, result.count("fmpjd running on port"), result.toString());
    }

    @Test
    void managementCommandsDoNotTakeLongerWithMoreMachines()
    {
        startDaemon();
        String[] hosts = new String[40];

        for(int i = 0; i < hosts.length; i++)
            hosts[i] = "127.0.0." + (i + 1);

        Path file = fastmpj.writeHostfile(hosts);
        Result result = fastmpj.run(Duration.ofSeconds(120), "fmpjdtrace", "-hostfile", file.toString(), "-port", String.valueOf(port));

        assertEquals(40, result.count("fmpjd running on port"), result.toString());
        assertTrue(result.elapsed().toMillis() < 3000, "40 machines took " + result.elapsed().toMillis() + " ms");
    }

    @Test
    void aLotOfOutputGoesThroughTheDaemonCompletely()
    {
        startDaemon();

        Result result = runJob(Duration.ofSeconds(120), 2, "flood");

        assertEquals(100_000, result.count("flood 0 "), "lines of rank 0");
        assertEquals(100_000, result.count("flood 1 "), "lines of rank 1");
        assertEquals(0, result.exitCode(), "exit code");
    }

    /** The end of a rank travels apart from its output, so the order of the two must not depend on that. */
    @Test
    void theOutputOfARankArrivesBeforeTheMessageOfItsEnd()
    {
        startDaemon();

        Result result = runJob(Duration.ofSeconds(30), 2, "exit", "3");

        int output = result.output().indexOf("rank 1 exiting with code 3");
        int abort = result.output().indexOf("Job aborted");

        assertTrue(output >= 0 && abort >= 0, result.toString());
        assertTrue(output < abort, "the message of the abort came before the last output of the rank that failed\n" + result);
    }

    @Test
    void theOutputCanBeTaggedWithTheRankThroughTheDaemon()
    {
        startDaemon();

        List<String> args = new ArrayList<>(List.of("-tag-output"));
        args.addAll(List.of(job(2, TestApps.PROBE, "quick")));
        Result result = fastmpj.start("fmpjexec", args.toArray(new String[0])).await(Duration.ofSeconds(60));

        assertEquals(1, result.count("[0]quick 0"), result.toString());
        assertEquals(1, result.count("[1]quick 1"), result.toString());
    }

    @Test
    void theErrorOutputOfARankGoesThroughTheDaemon()
    {
        startDaemon();

        Result result = runJob(Duration.ofSeconds(30), 2, "die");

        assertTrue(result.contains("rank 1 dies"), "the stack trace of the exception of rank 1 did not arrive\n" + result);
    }

    private static long openFiles(long pid) throws IOException
    {
        try(var files = Files.list(Path.of("/proc/" + pid + "/fd")))
        {
            return files.count();
        }
    }

    private static void sleep(Duration time)
    {
        try
        {
            Thread.sleep(time.toMillis());
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }
}
