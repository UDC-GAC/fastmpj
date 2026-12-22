package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Where the runtime finds its home and its configuration, and where it writes its log. Every test
 * gets a copy of the distribution of its own, because the logs are written into it.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class RuntimeConfigIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String USER = System.getProperty("user.name");
    private static final String RUNTIME_MAIN = "es.udc.gac.fastmpj.runtime.FMPJ";

    @TempDir
    Path tmp;

    FastMpjHome fastmpj;

    @BeforeEach
    void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
    }

    @AfterEach
    void cleanUp() throws IOException
    {
        // A test that makes the logs directory read-only must not stop the temporary directory from being deleted
        if(Files.isDirectory(fastmpj.logsDir()))
            Files.setPosixFilePermissions(fastmpj.logsDir(), PosixFilePermissions.fromString("rwxr-xr-x"));

        fastmpj.close();
    }

    /** Runs an example on two ranks, which is all that is needed to make the runtime start its parts. */
    private Result helloWorld()
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)),
                "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 1 of 2"), result.toString());
        return result;
    }

    /** Starts a daemon on a free port, which is also set in the configuration that the commands read. */
    private int startDaemon()
    {
        int port = Ports.free();
        fastmpj.setProperty("fmpjBootstrap", "manual");
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));
        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port",
                String.valueOf(port)).contains("fmpjd running on port")), "the daemon did not start on port " + port);
        return port;
    }

    private Result java(Map<String, String> env, String... args)
    {
        return fastmpj.startJava(tmp, env, args).await(TIMEOUT);
    }

    private static boolean hasStackTrace(Result result)
    {
        return result.contains("Exception in thread") || result.output().lines().anyMatch(line -> line.startsWith("\tat "));
    }

    private static boolean isLogOfTheUser(String name)
    {
        return Pattern.matches("runtime_" + Pattern.quote(USER) + "_.+\\.log", name);
    }

    // ---- Nothing is written when logging is off

    @Test
    void aLocalRunLeavesNoLogWithoutLogging()
    {
        helloWorld();

        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    @Test
    void aDaemonAndAJobLeaveNoLogWithoutLogging() throws IOException
    {
        int port = startDaemon();
        Path hostfile = fastmpj.writeHostfile("localhost");

        Result job = fastmpj.runIn(tmp, TIMEOUT, "fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport",
                String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertTrue(job.contains("Hello World from 1 of 2"), job.toString());

        Result exit = fastmpj.run(Duration.ofSeconds(30), "fmpjdexit", "-port", String.valueOf(port));
        assertTrue(exit.contains("stopped"), exit.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()));

        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    @Test
    void aDaemonStoppedByASignalLeavesNoLogWithoutLogging()
    {
        startDaemon();

        fastmpj.daemons().forEach(ProcessHandle::destroy);
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "the daemon did not stop");

        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    // ---- Where the log goes when logging is on

    @ParameterizedTest
    @ValueSource(strings = {"fmpjLogLevel=debug", "fmpjDebug=true"})
    void theLogGoesToTheLogsDirectoryOfTheHome(String setting) throws IOException
    {
        String[] keyValue = setting.split("=");
        fastmpj.setProperty(keyValue[0], keyValue[1]);

        helloWorld();

        List<String> files = FastMpjHome.files(fastmpj.logsDir());
        assertFalse(files.isEmpty(), "no log was written");
        assertTrue(files.stream().allMatch(RuntimeConfigIT::isLogOfTheUser), "names of the log files (no stale .lck expected): " + files);

        assumeTrue(Files.getFileStore(fastmpj.logsDir()).supportsFileAttributeView("posix"));

        for(String name : files)
            assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(fastmpj.logsDir().resolve(name)),
                    "permissions of " + name);
    }

    @Test
    void aReadOnlyHomeLogsToTheTemporaryDirectoryAndSaysSo() throws IOException
    {
        Files.setPosixFilePermissions(fastmpj.logsDir(), PosixFilePermissions.fromString("r-xr-xr-x"));
        assumeTrue(!Files.isWritable(fastmpj.logsDir()), "the logs directory is writable (running as root?)");

        Path temporary = Files.createDirectory(fastmpj.scratchDir().resolve("java-tmp"));
        fastmpj.setProperty("fmpjLogLevel", "debug");
        fastmpj.setProperty("fmpjDaemonJvmOpts", "-Xms64M -Xmx512M -Djava.io.tmpdir=" + temporary);

        Result result = helloWorld();

        Path fallback = temporary.resolve("fastmpj-" + USER);
        assertTrue(FastMpjHome.files(fallback).stream().anyMatch(RuntimeConfigIT::isLogOfTheUser), "files in " + fallback + ": " + FastMpjHome.files(fallback));
        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
        assertEquals(1, result.count(fallback.toString()), "the directory that is used instead has to be told once\n" + result);
    }

    @Test
    void theConfiguredLogDirectoryIsUsed()
    {
        Path directory = fastmpj.scratchDir().resolve("my-logs");
        fastmpj.setProperty("fmpjLogLevel", "debug");
        fastmpj.setProperty("fmpjLogDir", directory.toString());

        helloWorld();

        assertTrue(FastMpjHome.files(directory).stream().anyMatch(RuntimeConfigIT::isLogOfTheUser), "files in " + directory);
        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    @Test
    void theSystemPropertyOverridesTheConfiguredLogDirectory()
    {
        Path fromFile = fastmpj.scratchDir().resolve("logs-from-file");
        Path fromProperty = fastmpj.scratchDir().resolve("logs-from-property");
        fastmpj.setProperty("fmpjLogLevel", "debug");
        fastmpj.setProperty("fmpjLogDir", fromFile.toString());
        fastmpj.setProperty("fmpjDaemonJvmOpts", "-Xms64M -Xmx512M -Dfmpj.log.dir=" + fromProperty);

        helloWorld();

        assertTrue(FastMpjHome.files(fromProperty).stream().anyMatch(RuntimeConfigIT::isLogOfTheUser), "files in " + fromProperty);
        assertEquals(List.of(), FastMpjHome.files(fromFile));
    }

    @Test
    void anInvalidLogLevelIsReportedWithoutAStackTrace()
    {
        fastmpj.setProperty("fmpjLogLevel", "verbose");

        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjdscan", "-host", "localhost");

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains("fmpjLogLevel"), result.toString());
        assertTrue(result.contains("'verbose'"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void aLevelThatLogsNothingInANormalRunCreatesNoFile()
    {
        fastmpj.setProperty("fmpjLogLevel", "error");

        helloWorld();

        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    @Test
    void theLevelDecidesWhatIsLogged() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "info");
        helloWorld();
        String info = allLogs();

        assertTrue(info.startsWith("# FastMPJ "), "the file starts with the identification of the process\n" + info);
        assertTrue(info.contains(" INFO  [") && info.contains("Job started: processes=2"), info);
        assertFalse(info.contains(" DEBUG "), "debug records at the info level\n" + info);

        fastmpj.setProperty("fmpjLogLevel", "debug");
        helloWorld();
        String debug = allLogs();

        assertTrue(debug.contains(" DEBUG "), debug);
        assertTrue(debug.contains("Machines of the job: processes=2"), debug);
    }

    @Test
    void theRanksLogTheirLifeToTheSameDirectoryAndTheDevicesLogMessagesOnlyAtTrace() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "debug");
        helloWorld();
        String debug = allLogs();

        assertTrue(Pattern.compile(" DEBUG \\[.+\\] xxdev\\.niodev\\.NIODevice - ").matcher(debug).find(), "the ranks log what niodev does\n" + debug);
        assertFalse(debug.contains(" TRACE "), "a trace record at the debug level\n" + debug);

        fastmpj.setProperty("fmpjLogLevel", "trace");
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)),
                "-class", "es.udc.gac.fastmpj.examples.Ring");
        assertEquals(0, result.exitCode(), result.toString());

        assertTrue(Pattern.compile(" TRACE \\[.+\\] xxdev\\.niodev\\.").matcher(allLogs()).find(), "the messages are logged at the trace level");
    }

    @Test
    void theCollectivesLogTheAlgorithmThatTheyRun() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "debug");
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)),
                "-class", "es.udc.gac.fastmpj.examples.NumericalIntegrationPi", "1000");
        assertEquals(0, result.exitCode(), result.toString());
        String debug = allLogs();

        assertTrue(Pattern.compile(" DEBUG \\[.+\\] mpi\\.CollectiveLog - Collective algorithm selected: operation=Barrier, algorithm=.+, commRank=[01], commSize=2, count=0")
                .matcher(debug).find(), "the ranks say which algorithm Barrier runs\n" + debug);
        assertTrue(Pattern.compile(" DEBUG \\[.+\\] mpi\\.CollectiveLog - Collective algorithm selected: operation=Reduce, algorithm=.+, commRank=[01], commSize=2, count=1")
                .matcher(debug).find(), "the ranks say which algorithm Reduce runs\n" + debug);
        assertFalse(debug.contains("Collective call"), "the calls are only logged at the trace level\n" + debug);

        fastmpj.setProperty("fmpjLogLevel", "trace");
        result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)),
                "-class", "es.udc.gac.fastmpj.examples.NumericalIntegrationPi", "1000");
        assertEquals(0, result.exitCode(), result.toString());

        assertTrue(Pattern.compile(" TRACE \\[.+\\] mpi\\.CollectiveLog - Collective call: operation=Reduce, algorithm=.+, commRank=[01], commSize=2, count=1")
                .matcher(allLogs()).find(), "every call is logged at the trace level");
    }

    @Test
    void theCoreOfASmdevRunLogsToTheSameFileAsTheRuntime() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "debug");
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "smdev", "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertEquals(0, result.exitCode(), result.toString());

        assertTrue(Pattern.compile(" DEBUG \\[.+\\] xxdev\\.smdev\\.").matcher(allLogs()).find(), allLogs());
    }

    @Test
    void anOldDebugSettingOfNiodevIsIgnored() throws IOException
    {
        Files.writeString(fastmpj.path().resolve("conf").resolve("niodev.properties"), "debug=true\n");

        Result result = helloWorld();

        assertFalse(result.contains("->init"), "the old debug output of niodev\n" + result);
        assertEquals(List.of(), FastMpjHome.files(fastmpj.logsDir()));
    }

    @Test
    void theLogRecordsTheCommandButNotTheValuesOfTheEnvironment() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "debug");

        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "1", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(1)),
                "-env", "TOKEN=s3cr3t-value", "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertEquals(0, result.exitCode(), result.toString());

        String logs = allLogs();

        assertTrue(logs.contains("Command started: command=fmpjrun"), logs);
        assertTrue(logs.contains("TOKEN=***"), logs);
        assertFalse(logs.contains("s3cr3t-value"), "a value of -env is a secret that must not reach the log\n" + logs);
    }

    @Test
    void theDaemonLogsItsLifeAndTheJobsItRuns() throws IOException
    {
        fastmpj.setProperty("fmpjLogLevel", "info");
        int port = startDaemon();
        Path hostfile = fastmpj.writeHostfile("localhost");

        Result job = fastmpj.runIn(tmp, TIMEOUT, "fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport",
                String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertTrue(job.contains("Hello World from 1 of 2"), job.toString());

        fastmpj.run(Duration.ofSeconds(30), "fmpjdexit", "-port", String.valueOf(port));
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()));

        String logs = allLogs();
        assertTrue(logs.contains("Daemon started: port=" + port), logs);
        assertTrue(logs.contains("Job accepted: job=1"), logs);
        assertTrue(logs.contains("Job processes created"), logs);
        assertTrue(logs.contains("Stop order received"), logs);
    }

    /** The content of every log file of the home, one after the other (a file for each process). */
    private String allLogs() throws IOException
    {
        StringBuilder text = new StringBuilder();

        for(String name : FastMpjHome.files(fastmpj.logsDir()))
            text.append(Files.readString(fastmpj.logsDir().resolve(name)));

        return text.toString();
    }

    // ---- The home of the installation

    @Test
    void theHomeIsDeducedFromTheLocationOfTheJar()
    {
        Result result = java(Map.of("FMPJ_HOME", ""), RUNTIME_MAIN, "run", "-v");

        assertTrue(result.contains("Home:  " + fastmpj.path()), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aJobRunsWithoutFmpjHomeInTheEnvironment(String device)
    {
        // The ranks are other JVMs that do not have FMPJ_HOME in their environment: they receive -Dfmpj.home
        Result result = java(Map.of("FMPJ_HOME", ""), RUNTIME_MAIN, "run", "-np", "2", "-dev", device, "-dport",
                String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 0 of 2"), result.toString());
        assertTrue(result.contains("Hello World from 1 of 2"), result.toString());
    }

    @Test
    void theSystemPropertyOverridesTheEnvironmentForTheHome()
    {
        Result result = java(Map.of("FMPJ_HOME", tmp.resolve("not-a-home").toString()), "-Dfmpj.home=" + fastmpj.path(), RUNTIME_MAIN, "run", "-v");

        assertTrue(result.contains("Home:  " + fastmpj.path()), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void anInvalidHomeIsReportedWithoutAStackTrace()
    {
        // An explicit but wrong value is an error: it must not fall back to the location of the jar and hide the mistake
        Result result = java(Map.of("FMPJ_HOME", tmp.resolve("not-a-home").toString()), RUNTIME_MAIN, "run", "-v");

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains("FMPJ_HOME"), result.toString());
        assertTrue(result.contains("not-a-home"), "the message has to say which directory is wrong\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    // ---- The configuration file

    @Test
    void withoutTheRuntimePropertiesTheDefaultsApply() throws IOException
    {
        Files.delete(fastmpj.path().resolve("conf").resolve("runtime.properties"));

        helloWorld();
    }

    @Test
    void aPortThatIsNotANumberIsReportedWithoutAStackTrace()
    {
        fastmpj.setProperty("fmpjDaemonPort", "abc");

        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjdscan", "-host", "localhost");

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains("fmpjDaemonPort"), "the message has to name the property\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    // ---- The configuration of the protocol of the daemons

    @ParameterizedTest(name = "{0}={1} is reported as an error that names the property")
    @CsvSource({"fmpjHeartbeatInterval, abc", "fmpjHeartbeatInterval, 0", "fmpjHeartbeatInterval, -3", "fmpjDaemonTimeout, abc", "fmpjDaemonTimeout, 0",
            "fmpjDaemonClaimTimeout, abc", "fmpjDaemonClaimTimeout, 0", "fmpjDaemonMaxConnections, abc", "fmpjDaemonMaxConnections, 0"})
    void aValueThatIsNotAPositiveNumberOfTheDaemonSettingsIsReportedWithoutAStackTrace(String key, String value)
    {
        fastmpj.setProperty(key, value);

        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjdscan", "-host", "localhost");

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains(key), "the message has to name the property\n" + result);
        assertTrue(result.contains("'" + value + "'"), "the message has to show the value\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void aDaemonBoundToAnAddressThatDoesNotExistSaysSoAndDoesNotStart()
    {
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(Ports.free()));
        fastmpj.setProperty("fmpjDaemonBind", "no.such.host.invalid");

        var daemon = fastmpj.start("fmpjd");

        assertTrue(daemon.awaitOutput("fmpjDaemonBind", Duration.ofSeconds(20)), "the message has to name the property\n" + daemon.output());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "a daemon is running that cannot be bound where it was asked to");
        assertFalse(hasStackTrace(new Result(0, daemon.output(), false, Duration.ZERO)), daemon.output());
    }

    @Test
    void theSecretIsByDefaultInTheHiddenDirectoryOfTheHomeOfTheUserAndOnlyTheOwnerCanEnterIt() throws IOException
    {
        Path home = Files.createDirectories(tmp.resolve("user-home"));
        fastmpj.setProperty("fmpjSecretFile", "");

        Result result = java(Map.of(), "-Duser.home=" + home, RUNTIME_MAIN, "scan", "-host", "localhost", "-port", String.valueOf(Ports.free()));

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(Files.exists(home.resolve(".fastmpj").resolve("secret")), "no secret in ~/.fastmpj/secret\n" + result);
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home.resolve(".fastmpj"))));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home.resolve(".fastmpj").resolve("secret"))));
    }
}
