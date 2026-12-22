package es.udc.gac.fastmpj.xxdev;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import mpi.Intracomm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ConfigFileTest
{
    private static final String TESTDEV = "testdev.properties";

    @TempDir
    Path home;

    @AfterEach
    void clearTheSystemProperty()
    {
        System.clearProperty("fmpj.home");
    }

    private Path writeConf(String name, String content) throws IOException
    {
        Path conf = Files.createDirectories(home.resolve("conf"));
        return Files.writeString(conf.resolve(name), content);
    }

    @Test
    void withoutAnInstallationTheDefaultsOfTheJarApply()
    {
        Map<String, String> values = ConfigFile.load(TestDeviceProvider.class, TESTDEV, null);

        assertEquals("524288", values.get("SO_SNDBUF"));
        assertEquals("524288", values.get("SO_RCVBUF"));
    }

    @Test
    void everyFileOfTheCoreHasItsDefaults()
    {
        assertEquals("8192", ConfigFile.load(Intracomm.class, "collectives.properties", null).get("bcastSize"));
    }

    @Test
    void aFileOfTheInstallationOverridesOnlyTheKeysItDefines() throws IOException
    {
        writeConf(TESTDEV, "SO_SNDBUF=1024\nsomethingNew=yes\n");

        Map<String, String> values = ConfigFile.load(TestDeviceProvider.class, TESTDEV, home.toString());

        assertEquals("1024", values.get("SO_SNDBUF"));
        assertEquals("524288", values.get("SO_RCVBUF"));
        assertEquals("yes", values.get("somethingNew"));
    }

    @Test
    void aMissingFileOrDirectoryIsNotAnError() throws IOException
    {
        assertEquals("524288", ConfigFile.load(TestDeviceProvider.class, TESTDEV, home.toString()).get("SO_SNDBUF"));

        // A conf directory without the file, and a directory where the file should be
        Files.createDirectories(home.resolve("conf").resolve(TESTDEV));
        assertEquals("524288", ConfigFile.load(TestDeviceProvider.class, TESTDEV, home.toString()).get("SO_SNDBUF"));
    }

    @Test
    void aBlankInstallationMeansNone()
    {
        assertEquals("524288", ConfigFile.load(TestDeviceProvider.class, TESTDEV, " ").get("SO_SNDBUF"));
        assertEquals("524288", ConfigFile.load(TestDeviceProvider.class, TESTDEV, "").get("SO_SNDBUF"));
    }

    @Test
    void theSystemPropertyTellsWhereTheInstallationIs() throws IOException
    {
        writeConf(TESTDEV, "SO_SNDBUF=2048\n");
        System.setProperty("fmpj.home", home.toString());

        assertEquals("2048", ConfigFile.load(TestDeviceProvider.class, TESTDEV).get("SO_SNDBUF"));
    }

    @Test
    void aMalformedFileIsReportedWithItsPath() throws IOException
    {
        Path file = writeConf(TESTDEV, "SO_SNDBUF=\\u12\n");

        XxDevException e = assertThrows(XxDevException.class, () -> ConfigFile.load(TestDeviceProvider.class, TESTDEV, home.toString()));

        assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
    }

    @Test
    void anUnreadableFileIsReportedWithItsPath() throws IOException
    {
        Path file = writeConf(TESTDEV, "SO_SNDBUF=1\n");
        assumeTrue(Files.getFileStore(file).supportsFileAttributeView("posix"));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeTrue(!Files.isReadable(file), "the file is readable (running as root?)");

        XxDevException e = assertThrows(XxDevException.class, () -> ConfigFile.load(TestDeviceProvider.class, TESTDEV, home.toString()));

        assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
    }

    @Test
    void missingDefaultsAreAPackagingErrorThatSaysWhichFile()
    {
        XxDevException e = assertThrows(XxDevException.class, () -> ConfigFile.load(ConfigFile.class, "nothing.properties", null));

        assertTrue(e.getMessage().contains("nothing.properties"), e.getMessage());
    }

    @Test
    void theClassesThatReadConfigurationInitializeWithoutAnInstallation() throws ClassNotFoundException
    {
        // Before, FMPJ_HOME was required by the static initializers of these classes
        assumeTrue(System.getenv("FMPJ_HOME") == null, "FMPJ_HOME is set in the environment of the build");

        Class.forName("mpi.Intracomm");
    }
}
