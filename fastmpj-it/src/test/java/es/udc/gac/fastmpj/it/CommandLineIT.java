package es.udc.gac.fastmpj.it;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The command line of every command: help, version, usage errors and exit codes. Nothing here starts a
 * job or a daemon, so the commands end as soon as they have read their arguments, except where the
 * test says otherwise.
 */
class CommandLineIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    /**
     * What starts the daemon. {@code fmpjd} ends as soon as it has put the daemon in the background, so its
     * exit code says nothing about the daemon: the tests run the Java command directly.
     */
    private static final String[] DAEMON = {"es.udc.gac.fastmpj.runtime.FMPJ", "daemon"};

    private static final List<String> COMMANDS = List.of("fmpjrun", "fmpjexec", "fmpjd", "fmpjdboot", "fmpjdexit", "fmpjdallexit", "fmpjdscan",
            "fmpjdtrace", "fmpjdkilljobs");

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

    private static Result invoke(String command, String... args)
    {
        if(command.equals("fmpjd"))
        {
            String[] line = Stream.concat(Stream.of(DAEMON), Stream.of(args)).toArray(String[]::new);
            return fastmpj.startJava(tmp, Map.of(), line).await(TIMEOUT);
        }

        return fastmpj.runIn(tmp, TIMEOUT, command, args);
    }

    private static boolean hasStackTrace(Result result)
    {
        return result.contains("Exception in thread") || result.output().lines().anyMatch(line -> line.startsWith("\tat "));
    }

    private static Stream<Arguments> commandsAndHelpOptions()
    {
        return COMMANDS.stream().flatMap(command -> Stream.of("-h", "--help").map(option -> Arguments.of(command, option)));
    }

    private static Stream<Arguments> commandsAndVersionOptions()
    {
        return COMMANDS.stream().flatMap(command -> Stream.of("-v", "-V", "--version").map(option -> Arguments.of(command, option)));
    }

    /** The options that need a value, as {command, option}. */
    private static Stream<Arguments> optionsWithValue()
    {
        return Stream.of(Arguments.of("fmpjrun", "-np"), Arguments.of("fmpjrun", "-dev"), Arguments.of("fmpjrun", "-cp"),
                Arguments.of("fmpjrun", "-env"), Arguments.of("fmpjrun", "-port"), Arguments.of("fmpjrun", "-class"),
                Arguments.of("fmpjexec", "-np"), Arguments.of("fmpjexec", "-hostfile"), Arguments.of("fmpjd", "-port"),
                Arguments.of("fmpjdexit", "-port"), Arguments.of("fmpjdboot", "-hostfile"), Arguments.of("fmpjdboot", "-port"),
                Arguments.of("fmpjdboot", "-num"), Arguments.of("fmpjdallexit", "-num"), Arguments.of("fmpjdscan", "-host"),
                Arguments.of("fmpjdscan", "-port"), Arguments.of("fmpjdtrace", "-port"), Arguments.of("fmpjdkilljobs", "-num"));
    }

    /** Numeric options with a value that is not accepted, as {command, option, value}. */
    private static Stream<Arguments> wrongNumbers()
    {
        return Stream.of(Arguments.of("fmpjrun", "-np", "abc"), Arguments.of("fmpjrun", "-np", "0"), Arguments.of("fmpjrun", "-np", "-3"),
                Arguments.of("fmpjrun", "-npernode", "0"), Arguments.of("fmpjrun", "-dport", "abc"), Arguments.of("fmpjrun", "-psl", "1.5"),
                Arguments.of("fmpjrun", "-port", "80"), Arguments.of("fmpjexec", "-np", "abc"), Arguments.of("fmpjd", "-port", "abc"),
                Arguments.of("fmpjd", "-port", "80"), Arguments.of("fmpjdexit", "-port", "abc"), Arguments.of("fmpjdexit", "-port", "70000"),
                Arguments.of("fmpjdboot", "-num", "0"), Arguments.of("fmpjdboot", "-port", "abc"), Arguments.of("fmpjdallexit", "-num", "abc"),
                Arguments.of("fmpjdscan", "-port", "abc"), Arguments.of("fmpjdscan", "-port", "1024"), Arguments.of("fmpjdtrace", "-num", "-1"),
                Arguments.of("fmpjdkilljobs", "-port", "abc"));
    }

    // ---- Help and version

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("commandsAndHelpOptions")
    void helpIsShownAndIsNotAnError(String command, String option)
    {
        Result result = invoke(command, option);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.output().startsWith("Usage: " + command), "the help starts with the usage of the command\n" + result);
        assertFalse(result.contains("\t"), "tabs break the layout in a terminal with other tab stops\n" + result);
        assertFalse(result.contains("####"), result.toString());
        assertFalse(result.contains("FMPJ_HOMEC:"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("commandsAndVersionOptions")
    void versionIsShownAndIsNotAnError(String command, String option)
    {
        Result result = invoke(command, option);
        List<String> lines = result.output().lines().collect(Collectors.toList());

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(Pattern.matches("FastMPJ \\S+", lines.isEmpty() ? "" : lines.get(0)), "the first line is 'FastMPJ <version>', for scripts\n" + result);
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Home:") && line.contains(fastmpj.path().toString())), result.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Java:")), result.toString());
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("OS:")), result.toString());
    }

    @Test
    void theGeneralHelpListsEveryCommand()
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjdhelp");

        assertEquals(0, result.exitCode(), result.toString());

        for(String command : COMMANDS)
            assertTrue(result.output().lines().anyMatch(line -> line.matches("\\s*" + command + "\\b.*")), command + " is not listed\n" + result);
    }

    @Test
    void theGeneralHelpHasNoBoxNorTabs()
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjdhelp");

        assertFalse(result.contains("\t"), result.toString());
        assertFalse(result.contains("####"), result.toString());
    }

    // ---- Usage errors

    @ParameterizedTest(name = "{0} {1}")
    @ValueSource(strings = {"fmpjd --bogus", "fmpjdboot --bogus", "fmpjdexit --bogus", "fmpjdallexit --bogus", "fmpjdscan --bogus",
            "fmpjdtrace --bogus", "fmpjdkilljobs --bogus", "fmpjdscan bogus"})
    void anUnknownOptionIsAUsageError(String line)
    {
        String[] words = line.split(" ");
        Result result = invoke(words[0], words[1]);

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains(words[1]), "the message has to name what is wrong\n" + result);
        assertTrue(result.contains("-h"), "the message has to say where the help is\n" + result);
        assertTrue(result.output().lines().count() < 6, "an error is a line or two, not the whole usage\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("optionsWithValue")
    void anOptionWithoutItsValueIsAUsageError(String command, String option)
    {
        Result result = invoke(command, option);

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains(option), "the message has to name the option\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("wrongNumbers")
    void aWrongNumberIsAUsageError(String command, String option, String value)
    {
        Result result = invoke(command, option, value);

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains(option) && result.contains("'" + value + "'"), "the message has to say which option and which value\n" + result);
        assertFalse(hasStackTrace(result), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjrun", "fmpjexec"})
    void withoutAnApplicationItIsAUsageError(String command)
    {
        Result result = invoke(command, "-np", "2");

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("You have to specify a class or jar file"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void withoutArgumentsFmpjrunIsAUsageError()
    {
        Result result = invoke("fmpjrun");

        assertEquals(2, result.exitCode(), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void anUnknownBindingPolicyIsAUsageError()
    {
        Result result = invoke("fmpjrun", "-cpu-bind", "socket", "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("-cpu-bind") && result.contains("'socket'"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    @Test
    void theNativeMpiDeviceIsRefused()
    {
        Result result = invoke("fmpjrun", "-dev", "mpidev", "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("mpidev"), result.toString());
    }

    @Test
    void anEnvironmentVariableWithoutAValueHasToBeInTheShell()
    {
        Result result = invoke("fmpjrun", "-env", "NOVALUE", "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("-env") && result.contains("NOVALUE"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }

    // ---- Options that must keep working

    @ParameterizedTest
    @ValueSource(strings = {"-port", "--port", "-p", "--p"})
    void everyAliasOfAnOptionIsAccepted(String alias)
    {
        int port = Ports.free();
        Result result = invoke("fmpjdscan", alias, String.valueOf(port));

        assertTrue(result.contains("fmpjd NOT running on port " + port), result.toString());
    }

    @Test
    void anOptionAcceptsTheFormWithAnEqualsSign()
    {
        int port = Ports.free();
        Result result = invoke("fmpjdscan", "--port=" + port);

        assertTrue(result.contains("fmpjd NOT running on port " + port), result.toString());
    }

    @Test
    void fmpjrunAcceptsTheFormWithAnEqualsSign()
    {
        Result result = invoke("fmpjrun", "--np=2", "--dev=niodev", "--dport=" + Ports.freeRange(2), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 1 of 2"), result.toString());
    }

    @Test
    void theApplicationReceivesItsOwnArgumentsUntouched()
    {
        Result result = invoke("fmpjrun", "-np", "1", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(1)), "-cp",
                TestApps.classes().toString(), "-Decho.props=foo", "-Dfoo=bar", "-class", TestApps.ECHO, "x", "-y", "--z", "-np", "a b");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("prop foo=bar"), "an unknown option before the class goes to the JVM\n" + result);

        List<String> lines = result.output().lines().collect(Collectors.toList());

        // What comes after the class is the business of the application, even if it looks like an option of fmpjrun
        assertTrue(lines.containsAll(List.of("arg 0 [x]", "arg 1 [-y]", "arg 2 [--z]", "arg 3 [-np]", "arg 4 [a b]")), result.toString());
        assertFalse(result.contains("arg 5"), result.toString());
    }

    @Test
    void anEnvironmentVariableKeepsEverythingAfterTheFirstEqualsSign()
    {
        Result result = invoke("fmpjrun", "-np", "1", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(1)), "-cp",
                TestApps.classes().toString(), "-Decho.env=A,B", "-env", "A=b=c", "-env", "B=", "-class", TestApps.ECHO);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.output().lines().anyMatch(line -> line.equals("env A=b=c")), result.toString());
        assertTrue(result.output().lines().anyMatch(line -> line.equals("env B=")), result.toString());
    }

    // ---- Exit codes of the daemon commands

    @Test
    void stoppingADaemonThatIsNotThereFails()
    {
        int port = Ports.free();
        Result result = invoke("fmpjdexit", "-port", String.valueOf(port));

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("No fmpjd is running on port " + port), result.toString());
    }

    @Test
    void scanningAHostThatDoesNotExistIsAnError()
    {
        Result result = invoke("fmpjdscan", "-host", "no-such-host.invalid", "-port", String.valueOf(Ports.free()));

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains("no-such-host.invalid"), result.toString());
        assertFalse(hasStackTrace(result), result.toString());
    }
}
