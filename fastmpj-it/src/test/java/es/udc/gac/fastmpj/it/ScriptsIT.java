package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Signals;
import es.udc.gac.fastmpj.it.harness.TestApps;
import es.udc.gac.fastmpj.it.harness.Wait;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scripts of {@code bin/} themselves, apart from what the Java runtime does with its command line: where they run from (a home, a JDK, a working directory or a class path whose
 * names have spaces and quotes; a symbolic link to a script, without {@code FMPJ_HOME}), what they say when the installation or the JVM is not there, how they read
 * {@code fmpjDaemonJvmOpts}, {@code fmpjc}, the daemon surviving the end of the session that started it, and every option and error of {@code fmpjrun-ext}. Where the JVM is not
 * needed, a stand-in {@code java} prints the arguments that it got, one per line, as {@code arg[...]}.
 */
class ScriptsIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final String HOME_WITH_SPACES = "home with spaces and 'quotes' $HOME";

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static FastMpjHome spaced;
    static FastMpjHome options;
    static Path standIn;
    static Path realJdk;

    @BeforeAll
    static void extract() throws IOException
    {
        fastmpj = FastMpjHome.extract(tmp);
        spaced = FastMpjHome.extract(tmp, HOME_WITH_SPACES);
        options = FastMpjHome.extract(tmp, "options");

        String javaHome = System.getProperty("fastmpj.it.java.home", "");
        realJdk = Path.of(javaHome.isBlank() ? System.getProperty("java.home") : javaHome);

        Path java = Files.createDirectories(tmp.resolve("stand-in jdk").resolve("bin")).resolve("java");

        Files.writeString(java, "#!/bin/sh\nfor a in \"$@\"; do printf 'arg[%s]\\n' \"$a\"; done\n");
        java.toFile().setExecutable(true);
        standIn = tmp.resolve("stand-in jdk");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
        spaced.close();
        options.close();
    }

    @AfterEach
    void killLeftovers()
    {
        fastmpj.killAll();
        spaced.killAll();
    }

    private static Path directory(String name) throws IOException
    {
        return Files.createDirectories(tmp.resolve(name));
    }

    private static Path link(Path link, Path target) throws IOException
    {
        Files.createDirectories(link.getParent());

        if(Files.isSymbolicLink(link))
            return link;

        return Files.createSymbolicLink(link, target);
    }

    /** The arguments that the stand-in {@code java} printed. */
    private static List<String> arguments(Result result)
    {
        return result.output().lines().filter(l -> l.startsWith("arg[") && l.endsWith("]")).map(l -> l.substring(4, l.length() - 1)).collect(Collectors.toList());
    }

    private Result runWithStandIn(FastMpjHome home, String command, String... args)
    {
        return home.startIn(tmp, Map.of("JAVA_HOME", standIn.toString()), command, args).await(TIMEOUT);
    }

    // ---------------------------------------------------------------------------------------------------------------------------------------------------------------- names

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aHomeAWorkingDirectoryAndAClassPathWithSpacesRunAJob(String device) throws IOException
    {
        Path work = directory("work dir with 'quotes'");
        Path classes = link(tmp.resolve("app classes dir").resolve("a b"), TestApps.classes());

        Result result = spaced.runIn(work, TIMEOUT, "fmpjrun", "-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)), "-cp", classes.toString(), "-class", TestApps.ECHO,
                "one two", "it's", "$HOME");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(2, result.count("arg 0 [one two]"), result.toString());
        assertEquals(2, result.count("arg 1 [it's]"), result.toString());
        assertEquals(2, result.count("arg 2 [$HOME]"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjrun", "fmpjexec"})
    void aJdkWhoseNameHasSpacesIsUsed(String command) throws IOException
    {
        Path jdk = link(tmp.resolve("jdks").resolve("my jdk 'x'"), realJdk);

        Result result = fastmpj.startIn(tmp, Map.of("JAVA_HOME", jdk.toString()), command, "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)), "-cp",
                TestApps.classes().toString(), "-class", TestApps.PROBE, "quick").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("# JAVA_HOME       : <" + jdk + ">"), result.toString());
        assertEquals(2, result.count("quick "), result.toString());
    }

    // ---------------------------------------------------------------------------------------------------------------------------------------- symbolic links

    @Test
    void aSymbolicLinkToAScriptFindsTheHomeWithoutFmpjHome() throws IOException
    {
        Path link = link(tmp.resolve("links with spaces").resolve("run it"), spaced.path().resolve("bin").resolve("fmpjrun"));
        Path again = link(tmp.resolve("links with spaces").resolve("run it again"), link);

        for(Path script : List.of(link, again))
        {
            Result result = spaced.runLine(tmp, TIMEOUT, List.of("env", "-u", "FMPJ_HOME", script.toString(), "-np", "2", "-dev", "niodev", "-dport",
                    String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld"));

            assertEquals(0, result.exitCode(), script + "\n" + result);
            assertTrue(result.contains("Hello World from 0 of 2"), script + "\n" + result);
            assertTrue(result.contains("Hello World from 1 of 2"), script + "\n" + result);
        }
    }

    @Test
    void theHomeIsTheOneOfTheScriptAndNotTheOneOfTheLinkNorOfTheWorkingDirectory() throws IOException
    {
        // A link to fmpjdhelp in the lib directory of the other copy: the script resolves the link, so what it finds is the home that holds the script
        Path link = link(fastmpj.path().resolve("lib").resolve("link to help"), spaced.path().resolve("bin").resolve("fmpjdhelp"));

        Result result = spaced.runLine(fastmpj.path().resolve("lib"), TIMEOUT, List.of("env", "-u", "FMPJ_HOME", "JAVA_HOME=" + standIn, link.toString()));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(arguments(result).contains("-Djava.library.path=" + spaced.path().resolve("lib")), result.toString());
        assertFalse(arguments(result).stream().anyMatch(a -> a.contains(fastmpj.path().toString())), result.toString());
    }

    // ------------------------------------------------------------------------------------------------------------------------------ what is missing: home and java

    @ParameterizedTest
    @ValueSource(strings = {"fmpjrun", "fmpjexec", "fmpjc", "fmpjd", "fmpjdboot", "fmpjdexit", "fmpjdallexit", "fmpjdscan", "fmpjdtrace", "fmpjdkilljobs", "fmpjdhelp"})
    void aHomeThatIsNotAnInstallationIsRefusedWithAMessage(String command) throws IOException
    {
        Path notAHome = directory("not a home");

        Result result = fastmpj.startIn(tmp, Map.of("FMPJ_HOME", notAHome.toString()), command).await(TIMEOUT);

        assertEquals(127, result.exitCode(), result.toString());
        assertTrue(result.contains("FMPJ_HOME (" + notAHome + ") is not a FastMPJ installation"), result.toString());
        assertFalse(result.contains("Exception"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjrun", "fmpjexec", "fmpjc", "fmpjd", "fmpjdscan", "fmpjdhelp"})
    void aJavaHomeWithoutJavaIsRefusedWithAMessage(String command) throws IOException
    {
        Path nothing = tmp.resolve("no jdk here");

        Result result = fastmpj.startIn(tmp, Map.of("JAVA_HOME", nothing.toString()), command).await(TIMEOUT);

        assertEquals(127, result.exitCode(), result.toString());
        assertTrue(result.contains("java not found (" + nothing.resolve("bin").resolve("java") + "): set JAVA_HOME or add java to the PATH"), result.toString());
        assertFalse(result.contains("Exception"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjrun", "fmpjc", "fmpjd"})
    void withoutJavaInThePathAndWithoutJavaHomeItIsRefusedWithAMessage(String command) throws IOException
    {
        Path tools = directory("path without java");

        // Only what the scripts need before they look for java
        for(String tool : List.of("dirname", "readlink"))
        {
            Path found = Stream.of(System.getenv("PATH").split(":")).map(d -> Path.of(d, tool)).filter(Files::isExecutable).findFirst().orElse(null);
            org.junit.jupiter.api.Assumptions.assumeTrue(found != null, tool + " is not in the PATH");

            if(!Files.exists(tools.resolve(tool)))
                Files.createSymbolicLink(tools.resolve(tool), found);
        }

        Result result = fastmpj.startIn(tmp, Map.of("PATH", tools.toString(), "JAVA_HOME", ""), command).await(TIMEOUT);

        assertEquals(127, result.exitCode(), result.toString());
        assertTrue(result.contains("java not found (java): set JAVA_HOME or add java to the PATH"), result.toString());
    }

    // ----------------------------------------------------------------------------------------------------------------------------------------- JVM options

    private List<String> jvmOptionsFor(String properties, Path work) throws IOException
    {
        Files.writeString(options.path().resolve("conf").resolve("runtime.properties"), properties);

        Result result = options.startIn(work, Map.of("JAVA_HOME", standIn.toString()), "fmpjdhelp").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);
        int classPath = args.indexOf("-cp");

        assertTrue(classPath >= 0, "no -cp in " + args);
        assertEquals(List.of("es.udc.gac.fastmpj.runtime.FMPJ", "help"), args.subList(args.size() - 2, args.size()), result.toString());
        assertTrue(args.get(classPath + 2).startsWith("-Djava.library.path="), result.toString());

        return args.subList(0, classPath);
    }

    @ParameterizedTest(name = "jvmOptions[{index}] {0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', ignoreLeadingAndTrailingWhitespace = false, value = {
            "no key|# nothing here|-Xms64M -Xmx512M",
            "a key that is commented out|#fmpjDaemonJvmOpts=-Xmx5M|-Xms64M -Xmx512M",
            "the options|fmpjDaemonJvmOpts=-Xmx256M -Dx=1|-Xmx256M -Dx=1",
            "colon as separator|fmpjDaemonJvmOpts: -Xmx128M|-Xmx128M",
            "an equals sign inside a value|fmpjDaemonJvmOpts=-Dk=a=b -Dm=c|-Dk=a=b -Dm=c",
            "blanks around the key and at the end|  fmpjDaemonJvmOpts =  -Xmx3M   |-Xmx3M",
            "no value means no options|fmpjDaemonJvmOpts=|"})
    void theJvmOptionsOfTheConfigurationAreTheOnesOfTheJvm(String what, String properties, String expected) throws IOException
    {
        List<String> options = jvmOptionsFor(properties + "\n", directory("jvm options work"));

        assertEquals(expected == null || expected.isBlank() ? List.of() : List.of(expected.split(" ")), options, what);
    }

    @Test
    void theLastDefinitionOfTheJvmOptionsWins() throws IOException
    {
        assertEquals(List.of("-Xmx2M"), jvmOptionsFor("fmpjDaemonJvmOpts=-Xmx1M\nsomething=else\nfmpjDaemonJvmOpts=-Xmx2M\n", directory("jvm options work")));
    }

    @Test
    void aFileWithDosLineEndsGivesTheSameOptions() throws IOException
    {
        assertEquals(List.of("-Xmx4M", "-Dk=v"), jvmOptionsFor("other=1\r\nfmpjDaemonJvmOpts=-Xmx4M -Dk=v\r\nlast=2\r\n", directory("jvm options work")));
    }

    @Test
    void anOptionWithAWildcardIsNotExpandedByTheShell() throws IOException
    {
        Path work = directory("jvm options glob work");
        Files.writeString(work.resolve("-Xlog:gcfile"), "decoy");

        assertEquals(List.of("-Xlog:gc*"), jvmOptionsFor("fmpjDaemonJvmOpts=-Xlog:gc*\n", work));
    }

    // -------------------------------------------------------------------------------------------------------------------------------------- native access

    private static final String NATIVE_ACCESS = "--enable-native-access=ALL-UNNAMED";

    /** A stand-in JDK whose release file has the given version (no release file if it is null). */
    private static Path standInJdk(String name, String version) throws IOException
    {
        Path jdk = directory(name);
        Path java = Files.createDirectories(jdk.resolve("bin")).resolve("java");

        Files.writeString(java, "#!/bin/sh\nfor a in \"$@\"; do printf 'arg[%s]\\n' \"$a\"; done\n");
        java.toFile().setExecutable(true);

        if(version != null)
            Files.writeString(jdk.resolve("release"), "IMPLEMENTOR=\"Test\"\nJAVA_VERSION=\"" + version + "\"\nOS_NAME=\"Linux\"\n");

        return jdk;
    }

    @ParameterizedTest(name = "nativeAccess[{index}] java {0}")
    @CsvSource(delimiter = '|', value = {"25|true", "24|true", "24-ea|true", "24.0.1|true", "23.0.1|false", "21.0.2|false", "17.0.9+9|false", "11.0.20|false", "1.8.0_302|false",
            "not a version|false"})
    void theJvmOfTheUtilitiesGetsNativeAccessFromJava24(String version, boolean given) throws IOException
    {
        Path jdk = standInJdk("native access jdk " + version, version);
        Result result = fastmpj.startIn(directory("native access work"), Map.of("JAVA_HOME", jdk.toString()), "fmpjdhelp").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);

        assertEquals(given ? 1 : 0, args.stream().filter(NATIVE_ACCESS::equals).count(), args.toString());

        if(given)
            assertTrue(args.indexOf(NATIVE_ACCESS) < args.indexOf("-cp"), "the option has to be one of the JVM, before the class path: " + args);
    }

    @Test
    void aJdkWithoutReleaseFileGetsNoNativeAccess() throws IOException
    {
        Path jdk = standInJdk("native access jdk without release", null);
        Result result = fastmpj.startIn(directory("native access work"), Map.of("JAVA_HOME", jdk.toString()), "fmpjdhelp").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());
        assertFalse(arguments(result).contains(NATIVE_ACCESS), result.toString());
    }

    @Test
    void theJdkOfAJavaInThePathThatIsALinkIsTheOneThatTellsTheVersion() throws IOException
    {
        Path jdk = standInJdk("native access jdk linked", "25");
        Path linkDir = directory("native access path");
        Path java = linkDir.resolve("java");

        if(!Files.isSymbolicLink(java))
            Files.createSymbolicLink(java, jdk.resolve("bin").resolve("java"));

        Result result = fastmpj.startIn(directory("native access work"), Map.of("JAVA_HOME", "", "PATH", linkDir + ":" + System.getenv("PATH")), "fmpjdhelp").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(arguments(result).contains(NATIVE_ACCESS), result.toString());
    }

    @Test
    void anOptionOfNativeAccessOfTheConfigurationIsNotRepeated() throws IOException
    {
        Path jdk = standInJdk("native access jdk configured", "25");

        Files.writeString(options.path().resolve("conf").resolve("runtime.properties"), "fmpjDaemonJvmOpts=--enable-native-access=java.base -Xmx1M\n");

        Result result = options.startIn(directory("native access work"), Map.of("JAVA_HOME", jdk.toString()), "fmpjdhelp").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);

        assertEquals(List.of("--enable-native-access=java.base", "-Xmx1M"), args.subList(0, args.indexOf("-cp")), args.toString());
    }

    @ParameterizedTest(name = "nativeAccessExt[{index}] java {0}")
    @CsvSource(delimiter = '|', value = {"25|true", "21.0.2|false"})
    void theJvmOfTheExternalLauncherGetsNativeAccessFromJava24(String version, boolean given) throws IOException
    {
        Path jdk = standInJdk("native access jdk ext " + version, version);
        Result result = fastmpj.startIn(directory("native access work"), Map.of("JAVA_HOME", jdk.toString()), "fmpjrun-ext", "-spawner", "mpi", "-class", "some.App").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);

        assertEquals(given ? 1 : 0, args.stream().filter(NATIVE_ACCESS::equals).count(), args.toString());

        if(given)
            assertTrue(args.indexOf(NATIVE_ACCESS) < args.indexOf("-cp"), args.toString());
    }

    @Test
    void anOptionOfNativeAccessOfTheExternalLauncherIsNotRepeated() throws IOException
    {
        Path jdk = standInJdk("native access jdk ext given", "25");
        Result result = fastmpj.startIn(directory("native access work"), Map.of("JAVA_HOME", jdk.toString()), "fmpjrun-ext", "-spawner", "mpi", "--enable-native-access=java.base", "-class", "some.App")
                .await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);

        assertTrue(args.contains("--enable-native-access=java.base"), args.toString());
        assertFalse(args.contains(NATIVE_ACCESS), args.toString());
    }

    // ---------------------------------------------------------------------------------------------------------------------------------------------------- fmpjc

    @Test
    void fmpjcCompilesAgainstTheApiAndTheResultRuns() throws IOException
    {
        Path src = directory("source dir 'x'");
        Path out = directory("class dir 'y'");

        Files.writeString(src.resolve("Hi.java"), "public class Hi { public static void main(String[] a) throws Exception { mpi.MPI.Init(a); "
                + "System.out.println(\"hi from \" + mpi.MPI.COMM_WORLD.Rank() + \" of \" + mpi.MPI.COMM_WORLD.Size()); mpi.MPI.Finalize(); } }\n");

        Result compile = spaced.runIn(src, TIMEOUT, "fmpjc", "-d", out.toString(), "Hi.java");

        assertEquals(0, compile.exitCode(), compile.toString());
        assertTrue(Files.isRegularFile(out.resolve("Hi.class")), compile.toString());

        Result run = spaced.runIn(src, TIMEOUT, "fmpjrun", "-np", "2", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)), "-cp", out.toString(), "-class", "Hi");

        assertEquals(0, run.exitCode(), run.toString());
        assertTrue(run.contains("hi from 0 of 2"), run.toString());
        assertTrue(run.contains("hi from 1 of 2"), run.toString());
    }

    @Test
    void fmpjcReportsAnErrorOfTheSourceAndFails() throws IOException
    {
        Path src = directory("bad source dir");
        Files.writeString(src.resolve("Bad.java"), "public class Bad { void f() { mpi.MPI.NoSuchThing(); } }\n");

        Result result = fastmpj.runIn(src, TIMEOUT, "fmpjc", "-d", directory("bad class dir").toString(), "Bad.java");

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("NoSuchThing"), result.toString());
    }

    // -------------------------------------------------------------------------------------------------------------------------------------------------- fmpjd

    /**
     * A signal that is ignored when a process starts is ignored by everything that it starts, whatever its scripts do, so under {@code nohup} (or a CI job that starts its steps that way) the
     * daemon would survive SIGHUP with or without the script that is being tested.
     */
    private static boolean sighupIsIgnored() throws IOException
    {
        Path status = Path.of("/proc/self/status");

        if(!Files.isReadable(status))
            return false;

        for(String line : Files.readAllLines(status))
            if(line.startsWith("SigIgn:"))
                return (Long.parseUnsignedLong(line.substring("SigIgn:".length()).trim(), 16) & 1L) != 0;

        return false;
    }

    @Test
    void theDaemonSurvivesTheEndOfTheSessionThatStartedIt() throws IOException
    {
        org.junit.jupiter.api.Assumptions.assumeFalse(sighupIsIgnored(), "SIGHUP is ignored in this process (started with nohup?), so the test could not tell whether the script ignores it");

        int port = Ports.free();
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));
        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(port).contains("fmpjd running on port")), "the daemon did not start on port " + port);
        assertEquals(1, fastmpj.daemons().size(), fastmpj.daemons().toString());

        fastmpj.daemons().forEach(Signals::hangUp);

        // If the signal were not ignored the JVM would be shutting down by now
        assertFalse(Wait.until(Duration.ofSeconds(3), () -> fastmpj.daemons().isEmpty()), "the daemon ended when it was sent SIGHUP");
        assertTrue(scan(port).contains("fmpjd running on port"), scan(port).toString());
    }

    private Result scan(int port)
    {
        return fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(port));
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ fmpjrun-ext

    private static String after(List<String> args, String option)
    {
        int i = args.indexOf(option);
        assertTrue(i >= 0 && i + 1 < args.size(), option + " is not in " + args);
        return args.get(i + 1);
    }

    /** What follows the class of the runtime in the arguments that the JVM got. */
    private static List<String> runtimeArguments(List<String> args)
    {
        int i = args.indexOf("es.udc.gac.fastmpj.runtime.external.FMPJRun");
        assertTrue(i >= 0, "the runtime is not in " + args);
        return args.subList(i + 1, args.size());
    }

    @Test
    void theArgumentsOfTheApplicationReachItIntactAndItsOptionsAreNotTheOnesOfTheScript()
    {
        Result result = runWithStandIn(fastmpj, "fmpjrun-ext", "-spawner", "mpi", "-dev", "niodev", "-class", "some.App", "a b", "it's", "", "-dev", "smdev", "-nt", "7", "-h", "$HOME", "*");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(List.of("niodev", "1", "65536", "20000", "mpi", "some.App", "a b", "it's", "", "-dev", "smdev", "-nt", "7", "-h", "$HOME", "*"), runtimeArguments(arguments(result)));
    }

    @Test
    void theOptionsOfTheScriptAreHandedToTheRuntimeInOrder()
    {
        Result result = runWithStandIn(fastmpj, "fmpjrun-ext", "-spawner", "mpi", "-dev", "niodev", "-nt", "3", "-dport", "30001", "-psl", "1234", "-class", "some.App");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(List.of("niodev", "3", "1234", "30001", "mpi", "some.App"), runtimeArguments(arguments(result)));
    }

    @Test
    void theJvmArgumentsAndTheClassPathsAreKeptWhenTheyHaveSpacesAndTheHomeToo()
    {
        Result result = runWithStandIn(spaced, "fmpjrun-ext", "-spawner", "mpi", "-Dsome.prop=a b", "-Xmx64M", "-cp", "/x y/one.jar", "-classpath", "/z/two.jar", "-class", "some.App");

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);
        String classPath = after(args, "-cp");

        assertTrue(args.contains("-Dsome.prop=a b"), args.toString());
        assertTrue(args.contains("-Xmx64M"), args.toString());
        assertTrue(classPath.startsWith(spaced.path().resolve("lib").resolve("runtime.jar").toString()), classPath);
        assertTrue(classPath.contains(spaced.path().resolve("lib").resolve("niodev.jar").toString()), classPath);
        assertTrue(classPath.endsWith(":/x y/one.jar:/z/two.jar"), classPath);
        assertTrue(args.contains("-Djava.library.path=" + spaced.path().resolve("lib")), args.toString());
    }

    @Test
    void smdevGetsTheApplicationInUserClasspathAndNotInTheClassPath() throws IOException
    {
        Path work = directory("smdev work dir");

        Result result = fastmpj.startIn(work, Map.of("JAVA_HOME", standIn.toString()), "fmpjrun-ext", "-spawner", "mpi", "-dev", "smdev", "-nt", "2", "-cp", "/app dir", "-class", "some.App")
                .await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);

        assertTrue(after(args, "-cp").contains(fastmpj.path().resolve("lib").resolve("smdev-shared.jar").toString()), args.toString());
        assertFalse(after(args, "-cp").contains("/app dir"), args.toString());
        String userClassPath = args.stream().filter(x -> x.startsWith("-Duser.classpath=")).findFirst().orElse("");

        assertTrue(userClassPath.startsWith("-Duser.classpath=/app dir:" + work.toRealPath() + ":"), userClassPath);
        assertTrue(userClassPath.endsWith("mpj-examples.jar"), userClassPath);
        assertEquals(List.of("smdev", "2", "65536", "20000", "mpi", "some.App"), runtimeArguments(args));
    }

    @Test
    void aJarIsGivenToTheJvmWithItsAbsolutePath() throws IOException
    {
        Path work = directory("jar work dir");
        Files.writeString(work.resolve("app.jar"), "not really a jar");

        Result result = fastmpj.startIn(work, Map.of("JAVA_HOME", standIn.toString()), "fmpjrun-ext", "-spawner", "mpi", "-jar", "app.jar", "arg 1").await(TIMEOUT);

        assertEquals(0, result.exitCode(), result.toString());

        List<String> args = arguments(result);
        Path jar = work.toRealPath().resolve("app.jar");

        assertTrue(after(args, "-cp").endsWith(":" + jar), args.toString());
        assertEquals(List.of("niodev", "1", "65536", "20000", "mpi", jar.toString(), "arg 1"), runtimeArguments(args));
    }

    @Test
    void aSymbolicLinkToTheScriptFindsTheHomeWithoutFmpjHome() throws IOException
    {
        Path link = link(tmp.resolve("ext links").resolve("run ext"), spaced.path().resolve("bin").resolve("fmpjrun-ext"));

        Result result = spaced.runLine(tmp, TIMEOUT, List.of("env", "-u", "FMPJ_HOME", "JAVA_HOME=" + standIn, link.toString(), "-spawner", "mpi", "-class", "some.App"));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(after(arguments(result), "-cp").startsWith(spaced.path().resolve("lib").resolve("runtime.jar").toString()), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-h", "--help"})
    void helpEndsWithZeroAndAnEmptyCommandLineWithOne(String option)
    {
        Result help = runWithStandIn(fastmpj, "fmpjrun-ext", option);

        assertEquals(0, help.exitCode(), help.toString());
        assertTrue(help.contains("fmpjrun-ext [OPTIONS] -spawner <value> -class <class_name> | -jar <jar_file> [APP_ARGS]"), help.toString());

        Result empty = runWithStandIn(fastmpj, "fmpjrun-ext");

        assertEquals(1, empty.exitCode(), empty.toString());
        assertTrue(empty.contains("fmpjrun-ext [OPTIONS]"), empty.toString());
    }

    @ParameterizedTest(name = "wrongCommandLine[{index}] {0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', ignoreLeadingAndTrailingWhitespace = false, value = {
            "no class|-spawner mpi|you have to specify a class or jar file to be executed",
            "no spawner|-class some.App|you have to specify a spawner to be used",
            "an unknown spawner|-spawner foo -class some.App|unknown spawner 'foo' (valid values are mpi and alps)",
            "an option without a value|-spawner mpi -dev|option -dev requires a value",
            "a class without a name|-spawner mpi -class|option -class requires a value",
            "a jar that is not there|-spawner mpi -jar /no/such/file.jar|/no/such/file.jar: jar file not found",
            "a device that is not there|-spawner mpi -dev nodev -class some.App|nodev: device not found",
            "a port of zero|-spawner mpi -dport 0 -class some.App|the device port must be between 1 and 65535",
            "a port that is too big|-spawner mpi -dport 65536 -class some.App|the device port must be between 1 and 65535",
            "a port that is not a number|-spawner mpi -dport abc -class some.App|the device port must be between 1 and 65535",
            "a negative switch limit|-spawner mpi -psl -1 -class some.App|the protocol switch limit must be a non-negative integer",
            "a switch limit that is not a number|-spawner mpi -psl 1k -class some.App|the protocol switch limit must be a non-negative integer",
            "zero threads|-spawner mpi -nt 0 -class some.App|the number of threads must be an integer >= 1",
            "threads that are not a number|-spawner mpi -nt two -class some.App|the number of threads must be an integer >= 1",
            "alps without its spawner|-spawner alps -class some.App|alps-spawner not found"})
    void aWrongCommandLineEndsWithOneAndAMessage(String what, String line, String message)
    {
        Result result = runWithStandIn(fastmpj, "fmpjrun-ext", line.split(" "));

        assertEquals(1, result.exitCode(), what + "\n" + result);
        assertTrue(result.contains("fmpjrun-ext: "), what + "\n" + result);
        assertTrue(result.contains(message), what + "\n" + result);
        assertTrue(result.contains("Try 'fmpjrun-ext --help' for more information."), what + "\n" + result);
        assertTrue(arguments(result).isEmpty(), "the JVM was started: " + what + "\n" + result);
    }

    @Test
    void theValuesAreCheckedBeforeTheJvmIsStartedAndSoAreTheOnesOfAnApplicationNot()
    {
        // After -class everything belongs to the application, even what would be a wrong value for the script
        Result result = runWithStandIn(fastmpj, "fmpjrun-ext", "-spawner", "mpi", "-class", "some.App", "-dport", "0", "-nt", "x");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(List.of("niodev", "1", "65536", "20000", "mpi", "some.App", "-dport", "0", "-nt", "x"), runtimeArguments(arguments(result)));
    }

    /**
     * The script that starts a daemon through WMI cannot be run here (it needs Windows), and what a user sees when WMI refuses it is what
     * decides whether the cause is found: the two errors with a known cause and the codes of Win32_Process.Create that are most often
     * returned carry a line with the cause and a line with what to do. The behaviour was checked on two Windows 11 machines.
     */
    @Test
    void theWmiScriptSaysWhatToCheckForTheErrorsWhoseCauseIsKnown() throws IOException
    {
        String script = Files.readString(fastmpj.path().resolve("bin").resolve("fmpjd.vbs"));

        // 462 (0x1CE): the firewall; 70 (0x46): the filter of the remote logon of local administrators
        assertTrue(script.contains("Case 462"), "the error 462 has no hint");
        assertTrue(script.contains("Enable-NetFirewallRule -DisplayGroup \" & quote & \"Windows Management Instrumentation (WMI)\" & quote"), "the command for the firewall is not there");
        assertTrue(script.contains("Case 70"), "the error 70 has no hint");
        assertTrue(script.contains("LocalAccountTokenFilterPolicy /t REG_DWORD /d 1"), "the command for the registry key is not there");

        for(int code : new int[] {2, 3, 9, 21})
            assertTrue(script.replace("\r", "").contains("Case " + code + "\n\t\t\tCreateHint"), "the code " + code + " has no hint");

        // The exit code of the script is what the runtime checks: the hints do not change it
        assertTrue(script.contains("WScript.Quit errReturn"));
        assertTrue(script.contains("WScript.Quit 1"));
    }
}
