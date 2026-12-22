package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The builder gets the installation as an argument. The unit tests run in a JVM where {@code FMPJConfig.get()} finds
 * no installation and throws, so a command that is built here does not depend on it.
 */
class JvmCommandBuilderTest
{
    private static final String SEP = FMPJRuntimeUtil.OS_PATH_SEPARATOR;
    private static final String SLASH = File.separator;

    @TempDir
    Path tmp;

    private String home;
    private String lib;

    private FMPJConfig installation(String name, String javaHome, String ibvxHome) throws IOException
    {
        Path dir = Files.createDirectories(tmp.resolve(name).resolve("lib")).getParent();
        Map<String, String> env = new HashMap<>();
        env.put("FMPJ_HOME", dir.toString());

        if(javaHome != null)
            env.put("JAVA_HOME", javaHome);

        if(ibvxHome != null)
            env.put("IBVX_HOME", ibvxHome);

        home = dir.toString();
        lib = home + SLASH + "lib" + SLASH;
        return FMPJConfig.load(null, env, null);
    }

    private FMPJConfig installation() throws IOException
    {
        return installation("home", null, null);
    }

    private static JobSpec.Builder job(String device)
    {
        return JobSpec.builder().nprocs(4).device(device).psl(1000).wdir("/work").className("my.Main");
    }

    private static String path(String... entries)
    {
        return String.join(SEP, entries);
    }

    /** What the tests of the rest of the command see: a JVM that does not warn, whatever the Java of the machine that runs them. */
    private static List<String> command(JobSpec spec, FMPJConfig config, int rank, String hostfile, String topology, String cpuBind)
    {
        return new JvmCommandBuilder(spec, config, () -> 17).command(rank, hostfile, topology, cpuBind);
    }

    /** The real thing: the version of the JVM is read from the JDK of the installation. */
    private static List<String> realCommand(JobSpec spec, FMPJConfig config, int rank)
    {
        return new JvmCommandBuilder(spec, config).command(rank, "hosts", null, null);
    }

    private static final String RANK_LOG_CONFIG = "-Djava.util.logging.config.class=es.udc.gac.fastmpj.runtime.RankLogConfig";

    @Test
    void aJvmOptionOfTheUserCanReplaceTheLogConfigurationOfTheRanks() throws IOException
    {
        FMPJConfig config = installation();
        JobSpec spec = job("niodev").jvmArgs(List.of("-Djava.util.logging.config.class=my.Config")).build();

        List<String> command = command(spec, config, 0, "hosts", null, null);

        assertTrue(command.indexOf(RANK_LOG_CONFIG) < command.indexOf("-Djava.util.logging.config.class=my.Config"),
                "the option of the user comes last, so it wins: " + command);
    }

    @Test
    void theLogDirectoryThatTheUserGaveAsAPropertyIsPassedToTheRanksAndOtherwiseNothingIsPassed() throws IOException
    {
        String before = System.getProperty("fmpj.log.dir");

        try
        {
            System.clearProperty("fmpj.log.dir");
            assertTrue(command(job("niodev").build(), installation(), 0, "hosts", null, null).stream().noneMatch(argument -> argument.startsWith("-Dfmpj.log.dir")));

            System.setProperty("fmpj.log.dir", "/var/log/fastmpj");
            List<String> command = command(job("niodev").jvmArgs(List.of("-Dfmpj.log.dir=/mine")).build(), installation(), 0, "hosts", null, null);

            assertTrue(command.contains("-Dfmpj.log.dir=/var/log/fastmpj"), command.toString());
            assertTrue(command.indexOf("-Dfmpj.log.dir=/var/log/fastmpj") < command.indexOf("-Dfmpj.log.dir=/mine"), "the option of the user comes last and wins: " + command);
        }
        finally
        {
            if(before == null)
                System.clearProperty("fmpj.log.dir");
            else
                System.setProperty("fmpj.log.dir", before);
        }
    }

    @Test
    void aClusterJvmHasTheNamedPropertiesTheLibraryPathTheClassPathAndTheApplicationInThatOrder() throws IOException
    {
        FMPJConfig config = installation();
        JobSpec spec = job("niodev").devicePort(25000).jvmArgs(List.of("-Xmx64M", "-Dfoo=bar")).appArgs(List.of("a", "b")).build();

        assertEquals(List.of("java",
                "-Dmpj.rank=3", "-Dmpj.nprocs=4", "-Dxxdev.dev=niodev", "-Dxxdev.psl=1000", "-Dxxdev.port=25000", "-Dmpj.hostfile=/tmp/hostfile_1",
                "-Djava.library.path=" + lib, "-Dfmpj.home=" + home, RANK_LOG_CONFIG,
                "-Xmx64M", "-Dfoo=bar",
                "-cp", path(lib + "runtime.jar", lib + "mpj.jar", lib + "xxdev.jar", lib + "jhwloc.jar", lib + "mpj-examples.jar", lib + "niodev.jar", "/work"),
                "my.Main", "a", "b"),
                command(spec, config, 3, "/tmp/hostfile_1", null, null));
    }

    @Test
    void aMulticoreJvmRunsTheStarterWhichGetsTheUserClassPathOfTheThreadsAndNoHostfile() throws IOException
    {
        FMPJConfig config = installation();

        assertEquals(List.of("java",
                "-Dmpj.rank=0", "-Dmpj.nprocs=4", "-Dxxdev.dev=smdev", "-Dxxdev.psl=1000", "-Duser.classpath=/work",
                "-Djava.library.path=" + lib, "-Dfmpj.home=" + home, RANK_LOG_CONFIG,
                "-cp", path(lib + "runtime.jar", lib + "jhwloc.jar", lib + "smdev-shared.jar"),
                FMPJStarter.MULTICORE_CLASS_NAME, "my.Main"),
                command(job("smdev").build(), config, 0, "ignored", null, null));
    }

    @Test
    void theUserClassPathAndTheJarGoAfterTheLibrariesOfTheClusterRanks() throws IOException
    {
        FMPJConfig config = installation();
        JobSpec spec = job("niodev").userClasspath("/x/a.jar" + SEP + "/x/b.jar").jarName("/apps/app.jar").build();

        List<String> command = command(spec, config, 0, "h", null, null);
        String cp = command.get(command.indexOf("-cp") + 1);

        assertEquals(path(lib + "runtime.jar", lib + "mpj.jar", lib + "xxdev.jar", lib + "jhwloc.jar", lib + "mpj-examples.jar", lib + "niodev.jar", "/work",
                "/x/a.jar" + SEP + "/x/b.jar", "/apps/app.jar"), cp);
    }

    @Test
    void theThreadsOfSmdevGetTheUserClassPathFollowedByTheJarAndTheJvmOnlyItsOwnLibraries() throws IOException
    {
        FMPJConfig config = installation();
        JobSpec spec = job("smdev").userClasspath("/x/a.jar").jarName("/apps/app.jar").build();

        List<String> command = command(spec, config, 0, "h", null, null);

        assertTrue(command.contains("-Duser.classpath=/work" + SEP + "/x/a.jar" + SEP + "/apps/app.jar"), command.toString());
        assertEquals(path(lib + "runtime.jar", lib + "jhwloc.jar", lib + "smdev-shared.jar"), command.get(command.indexOf("-cp") + 1));
    }

    @Test
    void aJarWithoutUserClassPathIsAddedToTheThreadsOfSmdevAfterTheWorkingDirectory() throws IOException
    {
        List<String> command = command(job("smdev").jarName("/apps/app.jar").build(), installation(), 0, "h", null, null);

        assertTrue(command.contains("-Duser.classpath=/work" + SEP + "/apps/app.jar"), command.toString());
    }

    @Test
    void everyDeviceHasItsOwnJarInTheClassPathOfTheClusterRanks() throws IOException
    {
        FMPJConfig config = installation();

        for(String device : List.of("niodev", "ibvdev", "mpidev"))
        {
            List<String> command = command(job(device).build(), config, 0, "h", null, null);
            assertTrue(command.get(command.indexOf("-cp") + 1).contains(lib + device + ".jar" + SEP + "/work"), device);
        }
    }

    @Test
    void theCommandUsesTheInstallationItIsGivenAndTheJavaOfItsJavaHome() throws IOException
    {
        FMPJConfig first = installation("first", "/opt/jdk-a", null);
        String firstHome = home;
        FMPJConfig second = installation("second", "/opt/jdk-b", null);
        JobSpec spec = job("niodev").build();

        List<String> a = command(spec, first, 0, "h", null, null);
        List<String> b = command(spec, second, 0, "h", null, null);

        assertEquals("/opt/jdk-a" + SLASH + "bin" + SLASH + "java", a.get(0));
        assertTrue(a.contains("-Dfmpj.home=" + firstHome), a.toString());
        assertEquals("/opt/jdk-b" + SLASH + "bin" + SLASH + "java", b.get(0));
        assertTrue(b.contains("-Dfmpj.home=" + home), b.toString());
        assertFalse(b.contains("-Dfmpj.home=" + firstHome), b.toString());
    }

    @Test
    void withoutJavaHomeTheJavaOfThePathIsUsed() throws IOException
    {
        assertEquals("java", command(job("niodev").build(), installation(), 0, "h", null, null).get(0));
    }

    @Test
    void theNativeLibrariesOfIbvxAreInTheLibraryPathOnlyWhenTheyAreInAnotherDirectory() throws IOException
    {
        JobSpec spec = job("ibvdev").build();

        String same = command(spec, installation("same", null, null), 0, "h", null, null).stream()
                .filter(a -> a.startsWith("-Djava.library.path=")).findFirst().get();
        FMPJConfig other = installation("other", null, "/opt/ibvx");
        String different = command(spec, other, 0, "h", null, null).stream()
                .filter(a -> a.startsWith("-Djava.library.path=")).findFirst().get();

        assertEquals("-Djava.library.path=" + tmp.resolve("same") + SLASH + "lib" + SLASH, same);
        assertEquals("-Djava.library.path=" + lib + SEP + "/opt/ibvx" + SLASH + "lib" + SLASH, different);
    }

    @Test
    void ibvxHomeIsInTheEnvironmentOfTheRanksOfIbvdevOnly() throws IOException
    {
        FMPJConfig config = installation("ibvx", null, "/opt/ibvx");

        assertEquals(Map.of("IBVX_HOME", "/opt/ibvx"), new JvmCommandBuilder(job("ibvdev").build(), config).environment());
        assertEquals(Map.of(), new JvmCommandBuilder(job("niodev").build(), config).environment());
        assertEquals(Map.of(), new JvmCommandBuilder(job("smdev").build(), config).environment());
    }

    @Test
    void theEnvironmentOfTheUserIsKeptAndTheOneOfTheInstallationIsAddedToIt() throws IOException
    {
        FMPJConfig config = installation();
        Map<String, String> user = Map.of("A", "1", "B", "x=y");

        Map<String, String> env = new JvmCommandBuilder(job("ibvdev").env(user).build(), config).environment();

        assertEquals(Map.of("A", "1", "B", "x=y", "IBVX_HOME", home), env);
        assertEquals(user, new JvmCommandBuilder(job("niodev").env(user).build(), config).environment());
    }

    @Test
    void theBindingAndTheTopologyOfEachClusterRankFollowTheHostfile() throws IOException
    {
        JobSpec spec = job("niodev").cpuBinding(FMPJRuntimeUtil.CPU_BINDING_CORE).build();

        List<String> command = command(spec, installation(), 2, "/tmp/hostfile_1", "/tmp/topo.xml", "core:2");

        int hostfile = command.indexOf("-Dmpj.hostfile=/tmp/hostfile_1");
        assertEquals("-Dhwloc.topology=/tmp/topo.xml", command.get(hostfile + 1));
        assertEquals("-Dcpu.bind=core:2", command.get(hostfile + 2));
    }

    @Test
    void withoutTopologyOrBindingTheBindingOfTheJobIsTheDefaultOfThePolicy() throws IOException
    {
        JobSpec spec = job("niodev").cpuBinding(FMPJRuntimeUtil.CPU_BINDING_CORE).build();

        List<String> command = command(spec, installation(), 0, "h", null, null);

        assertTrue(command.contains("-Dhwloc.topology=file.xml"), command.toString());
        assertTrue(command.contains("-Dcpu.bind=core"), command.toString());
    }

    @Test
    void displayingTheBindingAloneAlsoAddsTheBindingProperties() throws IOException
    {
        JobSpec spec = job("niodev").displayBinding(true).build();

        List<String> command = command(spec, installation(), 0, "h", "/tmp/topo.xml", "none:true");

        assertTrue(command.contains("-Dhwloc.topology=/tmp/topo.xml"), command.toString());
        assertTrue(command.contains("-Dcpu.bind=none:true"), command.toString());
    }

    @Test
    void withoutBindingThereAreNoBindingProperties() throws IOException
    {
        for(String device : List.of("niodev", "smdev"))
        {
            List<String> command = command(job(device).build(), installation(), 0, "h", "/tmp/topo.xml", "none");

            assertTrue(command.stream().noneMatch(a -> a.startsWith("-Dhwloc.topology=") || a.startsWith("-Dcpu.bind=")), device + ": " + command);
        }
    }

    @Test
    void theBindingPropertiesOfMulticoreComeBeforeTheLibraryPath() throws IOException
    {
        JobSpec spec = job("smdev").cpuBinding(FMPJRuntimeUtil.CPU_BINDING_CORE).displayBinding(true).build();

        List<String> command = command(spec, installation(), 0, "h", null, "core:true");

        int userClasspath = command.indexOf("-Duser.classpath=/work");
        assertEquals("-Dhwloc.topology=file.xml", command.get(userClasspath + 1));
        assertEquals("-Dcpu.bind=core:true", command.get(userClasspath + 2));
        assertTrue(command.get(userClasspath + 3).startsWith("-Djava.library.path="));
    }

    @Test
    void eachCallBuildsItsOwnCommandAndNoneChangesTheNext() throws IOException
    {
        JvmCommandBuilder builder = new JvmCommandBuilder(job("niodev").build(), installation());

        List<String> first = builder.command(0, "/tmp/h0", "/tmp/t", "core:0");
        List<String> second = builder.command(1, "/tmp/h1", null, null);
        List<String> firstAgain = builder.command(0, "/tmp/h0", "/tmp/t", "core:0");

        assertNotEquals(first, second);
        assertEquals(first, firstAgain);
        assertTrue(second.contains("-Dmpj.rank=1"));
        assertFalse(second.contains("-Dmpj.hostfile=/tmp/h0"));
    }

    // ---- Native access (JDK 24 and later warn when a library is loaded without the option)

    private static final String NATIVE_ACCESS = "--enable-native-access=ALL-UNNAMED";

    /** A JDK that has only what is needed to know its version. */
    private String jdk(String name, String version) throws IOException
    {
        Path jdk = Files.createDirectories(tmp.resolve(name));

        if(version != null)
            Files.writeString(jdk.resolve("release"), "JAVA_VERSION=\"" + version + "\"\n");

        return jdk.toString();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"24", "24.0.1", "25", "25.0.1", "26-ea"})
    void aJvmThatWarnsWithoutItIsGivenTheNativeAccessOptionBeforeTheClassPath(String version) throws IOException
    {
        FMPJConfig config = installation("native-" + version, jdk("jdk-" + version, version), null);

        for(JobSpec spec : new JobSpec[] {job("niodev").build(), job("smdev").build()})
        {
            List<String> command = realCommand(spec, config, 0);

            assertEquals(1, command.stream().filter(NATIVE_ACCESS::equals).count(), version + ": " + command);
            assertTrue(command.indexOf(NATIVE_ACCESS) < command.indexOf("-cp"), "the JVM options come before the class path: " + command);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"23", "23.0.2", "21.0.2", "17.0.1+12", "11.0.22", "1.8.0_302"})
    void aJvmThatDoesNotWarnOrDoesNotKnowTheOptionIsNotGivenIt(String version) throws IOException
    {
        FMPJConfig config = installation("old-" + version, jdk("old-jdk-" + version, version), null);

        // On JDK 11 an option that the JVM does not know keeps it from starting
        assertFalse(realCommand(job("niodev").build(), config, 0).contains(NATIVE_ACCESS));
    }

    @Test
    void aJvmWhoseVersionIsNotKnownIsNotGivenTheOption() throws IOException
    {
        assertFalse(realCommand(job("niodev").build(), installation("unknown", jdk("jdk-no-release", null), null), 0).contains(NATIVE_ACCESS));
        assertFalse(realCommand(job("niodev").build(), installation("nojdk", "/opt/does-not-exist", null), 0).contains(NATIVE_ACCESS));
    }

    @Test
    void anOptionOfNativeAccessThatTheUserGaveIsNotRepeated() throws IOException
    {
        FMPJConfig config = installation("user-native", jdk("jdk-user", "25"), null);

        List<String> command = realCommand(job("niodev").jvmArgs(List.of("--enable-native-access=my.module")).build(), config, 0);

        assertEquals(List.of("--enable-native-access=my.module"), command.stream().filter(a -> a.startsWith("--enable-native-access")).collect(java.util.stream.Collectors.toList()));
    }

    @Test
    void theVersionIsReadOncePerBuilderAndNotOncePerRank() throws IOException
    {
        Path release = Path.of(jdk("jdk-once", "25")).resolve("release");
        FMPJConfig config = installation("once", release.getParent().toString(), null);
        JvmCommandBuilder builder = new JvmCommandBuilder(job("niodev").build(), config);

        assertTrue(builder.command(0, "hosts", null, null).contains(NATIVE_ACCESS));
        Files.writeString(release, "JAVA_VERSION=\"11\"\n");

        assertTrue(builder.command(1, "hosts", null, null).contains(NATIVE_ACCESS), "the file was read again for the second rank");
    }
}
