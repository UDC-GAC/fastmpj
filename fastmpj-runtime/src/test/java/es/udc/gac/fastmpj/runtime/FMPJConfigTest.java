package es.udc.gac.fastmpj.runtime;

import java.io.File;
import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FMPJConfigTest
{
    private static final String SLASH = File.separator;

    @TempDir
    Path tmp;

    /** A directory that looks like an installation: it has lib. */
    private Path installation(String name) throws IOException
    {
        return Files.createDirectories(tmp.resolve(name).resolve("lib")).getParent();
    }

    private Path writeConf(Path home, String content) throws IOException
    {
        return Files.writeString(Files.createDirectories(home.resolve("conf")).resolve("runtime.properties"), content);
    }

    private static FMPJConfig load(Path home) throws IOException
    {
        return FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString()), null);
    }

    private String error(String homeProperty, Map<String, String> env, Path deduced)
    {
        return assertThrows(FMPJConfigException.class, () -> FMPJConfig.load(homeProperty, env, deduced)).getMessage();
    }

    @Test
    void theDefaultsOfTheJarApplyWithoutAConfigurationFile() throws IOException
    {
        Path home = installation("home");

        FMPJConfig config = load(home);

        assertEquals(11030, config.daemonPort());
        assertEquals(10, config.daemon());
        assertEquals("auto", config.bootstrap());
        assertEquals("-Xms64M -Xmx512M", config.daemonJvmOpts());
        assertEquals(Level.OFF, config.logLevel());
        assertEquals("", config.logDirSetting());
    }

    @Test
    void theDirectoriesAreThoseOfTheInstallationAndEndWithTheSeparator() throws IOException
    {
        Path home = installation("home");

        FMPJConfig config = load(home);

        assertEquals(home.toString(), config.fmpjHome());
        assertEquals(home + SLASH + "lib" + SLASH, config.libDir());
        assertEquals(home + SLASH + "bin" + SLASH, config.binDir());
        assertEquals(home + SLASH + "logs" + SLASH, config.homeLogDir());
    }

    @Test
    void theSystemPropertyBeatsTheEnvironmentAndTheDeducedHome() throws IOException
    {
        Path fromProperty = installation("property");
        Path fromEnvironment = installation("environment");
        Path deduced = installation("deduced");

        assertEquals(fromProperty.toString(), FMPJConfig.load(fromProperty.toString(), Map.of("FMPJ_HOME", fromEnvironment.toString()), deduced).fmpjHome());
        assertEquals(fromEnvironment.toString(), FMPJConfig.load(null, Map.of("FMPJ_HOME", fromEnvironment.toString()), deduced).fmpjHome());
        assertEquals(deduced.toString(), FMPJConfig.load(null, Map.of(), deduced).fmpjHome());
    }

    @Test
    void aBlankValueIsAsIfItWasNotSet() throws IOException
    {
        Path fromEnvironment = installation("environment");
        Path deduced = installation("deduced");

        assertEquals(fromEnvironment.toString(), FMPJConfig.load(" ", Map.of("FMPJ_HOME", fromEnvironment.toString()), deduced).fmpjHome());
        assertEquals(deduced.toString(), FMPJConfig.load("", Map.of("FMPJ_HOME", " "), deduced).fmpjHome());
    }

    @Test
    void aWrongSystemPropertyIsAnErrorEvenIfOtherSourcesAreValid() throws IOException
    {
        Path wrong = tmp.resolve("not-a-home");

        String message = error(wrong.toString(), Map.of("FMPJ_HOME", installation("environment").toString()), installation("deduced"));

        assertTrue(message.contains("-Dfmpj.home"), message);
        assertTrue(message.contains(wrong.toString()), message);
    }

    @Test
    void aWrongEnvironmentVariableIsAnErrorEvenIfTheDeducedHomeIsValid() throws IOException
    {
        Path wrong = tmp.resolve("not-a-home");

        String message = error(null, Map.of("FMPJ_HOME", wrong.toString()), installation("deduced"));

        assertTrue(message.contains("FMPJ_HOME"), message);
        assertTrue(message.contains(wrong.toString()), message);
    }

    @Test
    void withoutAnyHomeTheMessageSaysHowToSetIt()
    {
        String message = error(null, Map.of(), null);

        assertTrue(message.contains("FMPJ_HOME is not set"), message);
        assertTrue(message.contains("-Dfmpj.home"), message);
    }

    @Test
    void theClassesOfABuildDirectoryDoNotHaveAHomeToDeduce()
    {
        assertNull(FMPJConfig.deduceHome());
    }

    @Test
    void aFileOfTheInstallationOverridesOnlyTheKeysItDefines() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjDaemonPort=12000\nfmpjBootstrap=ssh\nfmpjLogLevel=info\nfmpjLogDir=/var/log/fmpj\nfmpjDaemonJvmOpts=-Xmx64M\n");

        FMPJConfig config = load(home);

        assertEquals(12000, config.daemonPort());
        assertEquals("ssh", config.bootstrap());
        assertEquals(Level.INFO, config.logLevel());
        assertEquals("/var/log/fmpj", config.logDirSetting());
        assertEquals("-Xmx64M", config.daemonJvmOpts());
        assertEquals(10, config.daemon());
    }

    @Test
    void anEmptyListOfJvmOptionsMeansNoOptions() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjDaemonJvmOpts=\n");

        assertEquals("", load(home).daemonJvmOpts());
    }

    @Test
    void blanksAroundANumberAreIgnored() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjDaemonPort= 11031 \n");

        assertEquals(11031, load(home).daemonPort());
    }

    @Test
    void aPortThatIsNotValidIsReportedWithTheKeyTheValueAndTheFile() throws IOException
    {
        Path home = installation("home");

        for(String value : new String[] {"abc", "", "0", "1024", "65536", "-3", "1.5"})
        {
            Path file = writeConf(home, "fmpjDaemonPort=" + value + "\n");

            String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

            assertTrue(message.contains("fmpjDaemonPort"), message);
            assertTrue(message.contains("'" + value + "'"), message);
            assertTrue(message.contains(file.toString()), message);
        }
    }

    @Test
    void aDaemonImplementationThatIsNotANumberIsReported() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjDaemon=io\n");

        String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

        assertTrue(message.contains("fmpjDaemon"), message);
    }

    @Test
    void aMalformedFileIsReportedWithItsPath() throws IOException
    {
        Path home = installation("home");
        Path file = writeConf(home, "fmpjBootstrap=\\u12\n");

        String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

        assertTrue(message.contains(file.toString()), message);
    }

    @Test
    void anUnreadableFileIsReportedWithItsPath() throws IOException
    {
        Path home = installation("home");
        Path file = writeConf(home, "fmpjBootstrap=ssh\n");
        assumeTrue(Files.getFileStore(file).supportsFileAttributeView("posix"));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeTrue(!Files.isReadable(file), "the file is readable (running as root?)");

        String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

        assertTrue(message.contains(file.toString()), message);
    }


    @Test
    void everyLogLevelIsRecognizedWhateverTheCase() throws IOException
    {
        Path home = installation("home");
        Map<String, Level> levels = Map.of("off", Level.OFF, "ERROR", Level.ERROR, "Warn", Level.WARNING, "info", Level.INFO, "debug", Level.DEBUG,
                "TRACE", Level.TRACE);

        for(Map.Entry<String, Level> level : levels.entrySet())
        {
            writeConf(home, "fmpjLogLevel=" + level.getKey() + "\n");

            assertEquals(level.getValue(), load(home).logLevel(), level.getKey());
        }
    }

    @Test
    void aLogLevelThatDoesNotExistIsReportedWithTheKeyTheValueAndTheFile() throws IOException
    {
        Path home = installation("home");
        Path file = writeConf(home, "fmpjLogLevel=verbose\n");

        String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

        assertTrue(message.contains("fmpjLogLevel"), message);
        assertTrue(message.contains("'verbose'"), message);
        assertTrue(message.contains(file.toString()), message);
    }

    @Test
    void theOldDebugSwitchMeansAtLeastDebug() throws IOException
    {
        Path home = installation("home");

        writeConf(home, "fmpjDebug=true\n");
        assertEquals(Level.DEBUG, load(home).logLevel());

        writeConf(home, "fmpjDebug=true\nfmpjLogLevel=trace\n");
        assertEquals(Level.TRACE, load(home).logLevel());

        writeConf(home, "fmpjDebug=true\nfmpjLogLevel=info\n");
        assertEquals(Level.DEBUG, load(home).logLevel());

        writeConf(home, "fmpjDebug=false\nfmpjLogLevel=info\n");
        assertEquals(Level.INFO, load(home).logLevel());
    }

    @Test
    void javaCommandIsTheOneOfJavaHomeOrJustJava() throws IOException
    {
        Path home = installation("home");

        FMPJConfig without = FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString()), null);
        FMPJConfig blank = FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString(), "JAVA_HOME", " "), null);
        FMPJConfig with = FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString(), "JAVA_HOME", "/opt/jdk"), null);

        assertNull(without.javaHome());
        assertEquals("java", without.javaCommand());
        assertNull(blank.javaHome());
        assertEquals("java", blank.javaCommand());
        assertEquals("/opt/jdk", with.javaHome());
        assertEquals("/opt/jdk" + SLASH + "bin" + SLASH + "java", with.javaCommand());
    }

    @Test
    void ibvxHomeIsTheInstallationUnlessItIsSet() throws IOException
    {
        Path home = installation("home");

        FMPJConfig same = load(home);
        FMPJConfig other = FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString(), "IBVX_HOME", "/opt/ibvx"), null);

        assertEquals(home.toString(), same.ibvxHome());
        assertEquals(same.libDir(), same.ibvxLibDir());
        assertEquals("/opt/ibvx", other.ibvxHome());
        assertEquals("/opt/ibvx" + SLASH + "lib" + SLASH, other.ibvxLibDir());
    }

    @Test
    void ibvxHomeEqualToTheInstallationNeedsNoSecondLibraryPath() throws IOException
    {
        // JvmCommandBuilder adds IBVX_HOME/lib to the library path only if it is not the lib directory of the installation
        Path home = installation("home");

        FMPJConfig config = FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString(), "IBVX_HOME", home.toString()), null);

        assertEquals(config.libDir(), config.ibvxLibDir());
    }

    // ---- The settings of the protocol of the daemons

    @Test
    void theDefaultsOfTheProtocolAreThoseOfTheDecisions() throws IOException
    {
        FMPJConfig config = load(installation("home"));

        assertEquals(15, config.heartbeatInterval());
        assertEquals(5, config.daemonTimeout());
        assertEquals(256, config.daemonMaxConnections());
        assertEquals(32, config.maxParallel());
        assertEquals("", config.daemonBind());
        assertEquals(Path.of(System.getProperty("user.home"), ".fastmpj", "secret"), config.secretFile());
    }

    @Test
    void theSettingsOfTheProtocolAreReadFromTheFile() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjHeartbeatInterval=2\nfmpjDaemonTimeout=7\nfmpjDaemonMaxConnections=12\nfmpjDaemonBind=127.0.0.2\nfmpjSecretFile=/etc/fmpj/secret\n");

        FMPJConfig config = load(home);

        assertEquals(2, config.heartbeatInterval());
        assertEquals(7, config.daemonTimeout());
        assertEquals(12, config.daemonMaxConnections());
        assertEquals("127.0.0.2", config.daemonBind());
        assertEquals(Path.of("/etc/fmpj/secret"), config.secretFile());
    }

    @Test
    void aRelativeSecretFileIsRelativeToTheInstallationAndNotToTheDirectoryOfTheCommand() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjSecretFile=conf/secret\n");

        assertEquals(home.resolve("conf").resolve("secret"), load(home).secretFile());
    }

    @Test
    void theLimitOfSilenceIsThreeIntervals() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjHeartbeatInterval=4\n");

        assertEquals(12, load(home).heartbeatLimit());
    }

    @org.junit.jupiter.params.ParameterizedTest(name = "{0}={1} is reported with the key, the value and the file")
    @org.junit.jupiter.params.provider.CsvSource({"fmpjHeartbeatInterval, abc", "fmpjHeartbeatInterval, 0", "fmpjHeartbeatInterval, -3", "fmpjHeartbeatInterval, 3601",
            "fmpjHeartbeatInterval, 1.5", "fmpjDaemonTimeout, abc", "fmpjDaemonTimeout, 0", "fmpjDaemonTimeout, 3601", "fmpjDaemonMaxConnections, abc",
            "fmpjDaemonMaxConnections, 0", "fmpjDaemonMaxConnections, 100001", "fmpjMaxParallel, abc", "fmpjMaxParallel, 0", "fmpjMaxParallel, -1",
            "fmpjMaxParallel, 1001", "fmpjMaxParallel, 2.5"})
    void aValueOfTheDaemonSettingsThatIsNotInItsRangeIsReported(String key, String value) throws IOException
    {
        Path home = installation("home");
        Path file = writeConf(home, key + "=" + value + "\n");

        String message = assertThrows(FMPJConfigException.class, () -> load(home)).getMessage();

        assertTrue(message.contains(key) && message.contains("'" + value + "'") && message.contains(file.toString()), message);
    }

    @Test
    void theLimitsOfTheSettingsAreAccepted() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjHeartbeatInterval=1\nfmpjDaemonTimeout=3600\nfmpjDaemonMaxConnections=100000\nfmpjMaxParallel=1000\n");

        FMPJConfig config = load(home);

        assertEquals(1, config.heartbeatInterval());
        assertEquals(3600, config.daemonTimeout());
        assertEquals(100000, config.daemonMaxConnections());
        assertEquals(1000, config.maxParallel());
    }

    @Test
    void theNumberOfNodesThatACommandWorksOnAtOnceIsReadFromTheFile() throws IOException
    {
        Path home = installation("home");
        writeConf(home, "fmpjMaxParallel=1\n");

        assertEquals(1, load(home).maxParallel());
    }
}
