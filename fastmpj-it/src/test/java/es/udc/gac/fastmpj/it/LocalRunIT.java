package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.TestApps;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code fmpjrun} on one machine: no daemons are involved, the ranks are started directly. */
class LocalRunIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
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

    /** Runs {@code fmpjrun} with the application of the tests. */
    private Result run(Duration timeout, String device, int np, String app, String... appArgs)
    {
        return runWith("fmpjrun", timeout, device, np, app, appArgs);
    }

    private Result runWith(String command, Duration timeout, String device, int np, String app, String... appArgs)
    {
        return fastmpj.runIn(tmp, timeout, command, options(device, np, "-cp", TestApps.classes().toString(), "-class", app, appArgs));
    }

    private static String[] options(String device, int np, String option, String value, String kind, String app, String[] appArgs)
    {
        List<String> args = new ArrayList<>(List.of("-np", String.valueOf(np), "-dev", device, "-dport", String.valueOf(Ports.freeRange(np)),
                option, value, kind, app));
        args.addAll(List.of(appArgs));
        return args.toArray(new String[0]);
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void examplesRunWithoutClasspath(String device)
    {
        // The quick start: the examples jar is always in the class path of the application
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)),
                "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 0 of 2"), result.toString());
        assertTrue(result.contains("Hello World from 1 of 2"), result.toString());
    }

    /** The runtime does not know the protocol switch limit of each device, so it only shows the one that the user chose */
    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void theHeaderSaysWhoChoseTheProtocolSwitchLimit(String device)
    {
        List<String> command = List.of("-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", command.toArray(new String[0]));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("# PSL (bytes)     : <device default>"), result.toString());

        List<String> withLimit = new ArrayList<>(List.of("-psl", "1000"));
        withLimit.addAll(command);
        result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", withLimit.toArray(new String[0]));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("# PSL (bytes)     : <1000>"), result.toString());
    }

    @Test
    void theCommandsRunWithTheJdkThatWasAskedFor()
    {
        String javaHome = System.getProperty("fastmpj.it.java.home", "");
        org.junit.jupiter.api.Assumptions.assumeFalse(javaHome.isBlank(), "no JDK was asked for with -Dfastmpj.it.java.home");

        Result result = run(TIMEOUT, "niodev", 2, TestApps.PROBE, "quick");

        assertTrue(result.contains("# JAVA_HOME       : <" + javaHome + ">"), result.toString());
        assertEquals(2, result.count("quick "), result.toString());
    }

    /**
     * JDK 24 and later warn when a native library is loaded without {@code --enable-native-access} (ibvdev, mpidev and the binding of
     * the cores do), and JDK 11 does not start with an option that it does not know: the ranks get it from the version that runs them.
     */
    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void theRanksOfAJdkThatWarnsAboutNativeLibrariesAreGivenTheOptionThatSilencesIt(String device)
    {
        Result result = run(TIMEOUT, device, 2, TestApps.PROBE, "jvmargs");

        java.util.regex.Matcher feature = java.util.regex.Pattern.compile("jvmargs 0 feature=(\\d+) ").matcher(result.output());
        assertTrue(feature.find(), result.toString());
        int major = Integer.parseInt(feature.group(1));

        assertEquals(major >= 24, result.contains("--enable-native-access=ALL-UNNAMED"), "the JDK of the ranks is " + major + "\n" + result);
        assertEquals(0, result.exitCode(), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void everyLineOfTheOutputArrives(String device)
    {
        // Line feeds, carriage returns, both together, and a last line without terminator
        Result lines = run(TIMEOUT, device, 2, TestApps.PROBE, "crlf");

        for(String line : new String[] {"a0", "b0", "c0", "a1", "b1", "c1"})
            assertTrue(lines.output().lines().anyMatch(line::equals), "missing " + line + "\n" + lines);

        Result unterminated = run(TIMEOUT, device, 2, TestApps.PROBE, "nonl");

        // With smdev the ranks share the output stream, so their unterminated lines end up in the same line
        assertTrue(unterminated.contains("last-no-newline-0"), unterminated.toString());
        assertTrue(unterminated.contains("last-no-newline-1"), unterminated.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aVeryLongLineDoesNotStopTheJob(String device)
    {
        Result result = run(TIMEOUT, device, 2, TestApps.PROBE, "longline");

        assertTrue(result.contains("after-long 0"), "the job lost its output after a line of 100,000 characters\n" + tail(result));
        assertTrue(result.contains("after-long 1"), tail(result));
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aLotOfOutputIsRelayedCompletely(String device)
    {
        Result result = run(Duration.ofSeconds(120), device, 2, TestApps.PROBE, "flood");

        assertEquals(100_000, result.count("flood 0 "), "lines of rank 0");
        assertEquals(100_000, result.count("flood 1 "), "lines of rank 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aJarWithClassPathRunsFromAnotherDirectory(String device) throws IOException
    {
        Path jar = TestApps.createJarWithDependency(Files.createDirectory(tmp.resolve("jar-" + device)));
        Path elsewhere = Files.createDirectory(tmp.resolve("cwd-" + device));

        Result result = fastmpj.runIn(elsewhere, TIMEOUT, "fmpjrun", "-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)),
                "-jar", jar.toString());

        // The Class-Path of the manifest is relative to the jar, not to the working directory; each rank loads the
        // application on its own, so none sees the counter of the other
        assertTrue(result.contains("rank 0 counter=1 dep-loaded"), result.toString());
        assertTrue(result.contains("rank 1 counter=1 dep-loaded"), result.toString());
    }

    @Test
    void aFailingRankIsDetectedAndTheOthersAreKilled()
    {
        long start = System.nanoTime();
        Result result = run(Duration.ofSeconds(30), "niodev", 2, TestApps.PROBE, "fail", "20");

        assertFalse(result.timedOut(), result.toString());
        assertTrue(result.contains("rank 1 failing"), result.toString());
        assertTrue(result.contains("Job aborted: rank 1 on host"), result.toString());
        assertTrue(result.contains("exited with code 3; terminating the remaining 1 processes"), result.toString());
        assertFalse(result.contains("survived"), "the other rank should have been killed\n" + result);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(15)) < 0);
    }

    @Test
    void aFailingRankGivesANonZeroExitCode()
    {
        Result result = run(Duration.ofSeconds(30), "niodev", 2, TestApps.PROBE, "fail", "20");

        assertFalse(result.timedOut(), result.toString());
        assertNotEquals(0, result.exitCode(), result.toString());
    }

    @Test
    void aRankThatThrowsEndsAnSmdevJob()
    {
        Result result = run(Duration.ofSeconds(20), "smdev", 2, TestApps.PROBE, "die");

        assertFalse(result.timedOut(), "the job is still running after 20 s\n" + result);
        assertNotEquals(0, result.exitCode(), result.toString());
    }

    @Test
    void aRankThatThrowsEndsANiodevJob()
    {
        Result result = run(Duration.ofSeconds(30), "niodev", 2, TestApps.PROBE, "die");

        assertFalse(result.timedOut(), result.toString());
        assertTrue(result.contains("rank 1 dies"), result.toString());
    }

    /**
     * The job ends with the code of the rank that failed: the one it exits with, 128 + n if a signal killed
     * it, 1 for an exception, and that of {@code Abort}; an {@code Abort} whose code does not fit in the exit status
     * (a multiple of 256) must not look like a success. The other rank would stay for 20 s: it has to be killed.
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
            "smdev,  abort, 0,   1",
            "niodev, abort, 256, 1",
            "smdev,  abort, 256, 1"})
    void theJobEndsWithTheExitCodeOfTheRankThatFailed(String device, String mode, String argument, int expected)
    {
        Result result = run(Duration.ofSeconds(30), device, 2, TestApps.PROBE, mode, argument);

        assertFalse(result.timedOut(), "the job did not end\n" + result);
        assertEquals(expected, result.exitCode(), result.toString());
        assertFalse(result.contains("survived"), "the other rank should have been killed\n" + result);
        assertTrue(result.elapsed().compareTo(Duration.ofSeconds(15)) < 0, "the other rank was not killed: " + result.elapsed());
    }

    @ParameterizedTest
    @CsvSource({"niodev", "smdev"})
    void aFailureSaysWhichRankFailedAndHow(String device)
    {
        Result result = run(Duration.ofSeconds(30), device, 2, TestApps.PROBE, "exit", "3");

        // With smdev the runtime sees one process for all the ranks, so it names the range of ranks
        String who = device.equals("niodev") ? "rank 1 on host" : "ranks 0-1 on host";
        assertTrue(result.contains("Job aborted: " + who), result.toString());
        assertTrue(result.contains("exited with code 3"), result.toString());
    }

    @Test
    void anAbortWithCodeZeroSaysThatItWasAnAbort()
    {
        Result result = run(Duration.ofSeconds(30), "niodev", 2, TestApps.PROBE, "abort", "0");

        assertTrue(result.contains("Abort(0)"), result.toString());
    }

    @ParameterizedTest
    @CsvSource({"niodev", "smdev"})
    void theFirstRankToFailDecidesTheExitCode(String device)
    {
        // Rank 1 fails with 5; rank 2 would fail with 6 three seconds later, but the job is aborted before
        Result result = run(Duration.ofSeconds(30), device, 3, TestApps.PROBE, "first");

        assertEquals(5, result.exitCode(), result.toString());
        assertFalse(result.contains("rank 2 exiting"), result.toString());
    }

    @ParameterizedTest
    @CsvSource({"niodev, exit, 3", "smdev, exit, 3", "niodev, abort, 7", "smdev, abort, 7"})
    void fmpjexecEndsWithTheSameCodeAsFmpjrun(String device, String mode, int expected)
    {
        Result result = runWith("fmpjexec", Duration.ofSeconds(30), device, 2, TestApps.PROBE, mode, String.valueOf(expected));

        assertFalse(result.timedOut(), result.toString());
        assertEquals(expected, result.exitCode(), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void fmpjrunAndFmpjexecRunTheSameJobTheSameWay(String device)
    {
        Result run = run(TIMEOUT, device, 2, TestApps.PROBE, "quick");
        Result exec = runWith("fmpjexec", TIMEOUT, device, 2, TestApps.PROBE, "quick");

        assertEquals(0, run.exitCode(), run.toString());
        assertEquals(0, exec.exitCode(), exec.toString());
        assertEquals(appLines(run), appLines(exec));
        assertEquals(2, appLines(run).size(), run.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aRankThatFinishesBeforeTheOthersIsNotAFailure(String device)
    {
        Result result = run(Duration.ofSeconds(30), device, 2, TestApps.PROBE, "early", "3");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("end 0"), result.toString());
        assertTrue(result.contains("end 1"), result.toString());
    }

    /** What the application printed, sorted (with smdev the ranks share the output stream). */
    private static List<String> appLines(Result result)
    {
        return result.output().lines().filter(line -> line.startsWith("quick ")).sorted().collect(Collectors.toList());
    }

    @Test
    void withoutAnApplicationItIsAnError()
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2");

        assertNotEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("You have to specify a class or jar file"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-h", "-v"})
    void helpAndVersionAreNotErrors(String option)
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", option);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.output().length() > 100, result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-3"})
    void aWrongNumberOfProcessesIsReportedWithoutAStackTrace(String np)
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", np, "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.exitCode(), result.toString());
        assertFalse(result.contains("Exception in thread"), result.toString());
        assertFalse(result.output().lines().anyMatch(line -> line.startsWith("\tat ")), result.toString());
    }

    /** The end of a long output, so that a failure message is readable. */
    private static String tail(Result result)
    {
        String output = result.output();
        return output.length() <= 600 ? output : "..." + output.substring(output.length() - 600);
    }
}
