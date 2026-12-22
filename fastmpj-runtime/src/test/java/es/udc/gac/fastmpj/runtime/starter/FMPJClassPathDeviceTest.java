package es.udc.gac.fastmpj.runtime.starter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import es.udc.gac.fastmpj.runtime.FMPJUsageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The device that a job asks for has to be in the installation: a name that is not, such as the removed iodev, is a mistake
 * of the command line that says which devices there are, and not a rank that fails to find it.
 */
class FMPJClassPathDeviceTest
{
    @TempDir
    Path dir;

    private String lib(String... jars) throws IOException
    {
        Path lib = Files.createDirectory(dir.resolve("lib"));

        for(String jar : jars)
            Files.createFile(lib.resolve(jar));

        return lib + java.io.File.separator;
    }

    private static final String[] INSTALLATION = {"runtime.jar", "mpj.jar", "xxdev.jar", "mpj-examples.jar", "jhwloc.jar", "niodev.jar", "ibvdev.jar",
            "smdev-shared.jar", "smdev-unshared.jar", "libibvx.so", "notes.txt", "mxdev.jar.orig"};

    @Test
    void aDeviceThatIsInstalledIsAccepted() throws IOException
    {
        String lib = lib(INSTALLATION);

        assertDoesNotThrow(() -> FMPJClassPath.requireDevice(lib, "niodev"));
        assertDoesNotThrow(() -> FMPJClassPath.requireDevice(lib, "ibvdev"));
        assertDoesNotThrow(() -> FMPJClassPath.requireDevice(lib, "smdev"));
    }

    @Test
    void aDeviceThatIsNotInstalledIsAUsageErrorThatListsTheOnesThatAre() throws IOException
    {
        String lib = lib(INSTALLATION);

        FMPJUsageException e = assertThrows(FMPJUsageException.class, () -> FMPJClassPath.requireDevice(lib, "iodev"));

        assertTrue(e.getMessage().contains("iodev: device not found"), e.getMessage());
        // exactly the devices, and no jar of the library nor any other file of the directory
        assertTrue(e.getMessage().endsWith("the devices of this installation are ibvdev, niodev, smdev"), e.getMessage());
    }

    @Test
    void smdevNeedsItsTwoJars() throws IOException
    {
        String lib = lib("runtime.jar", "niodev.jar", "smdev-shared.jar");

        FMPJUsageException e = assertThrows(FMPJUsageException.class, () -> FMPJClassPath.requireDevice(lib, "smdev"));

        assertTrue(e.getMessage().contains("smdev: device not found"), e.getMessage());
        assertTrue(e.getMessage().contains("niodev"), e.getMessage());
        assertTrue(!e.getMessage().contains("niodev, smdev"), "smdev is listed although it lacks a jar: " + e.getMessage());
    }

    @Test
    void aDeviceThatIsAJarOfItsOwnIsListedToo() throws IOException
    {
        String lib = lib("runtime.jar", "niodev.jar", "mydev.jar");

        assertDoesNotThrow(() -> FMPJClassPath.requireDevice(lib, "mydev"));
        assertTrue(assertThrows(FMPJUsageException.class, () -> FMPJClassPath.requireDevice(lib, "other")).getMessage().contains("mydev, niodev"));
    }

    @Test
    void theDevicesAreListedInAlphabeticalOrder() throws IOException
    {
        String lib = lib("runtime.jar", "zdev.jar", "bdev.jar", "qdev.jar", "adev.jar", "mdev.jar", "ydev.jar", "cdev.jar");

        assertTrue(assertThrows(FMPJUsageException.class, () -> FMPJClassPath.requireDevice(lib, "x")).getMessage()
                .endsWith("are adev, bdev, cdev, mdev, qdev, ydev, zdev"));
    }

    @Test
    void anInstallationWithoutDevicesSaysSo() throws IOException
    {
        String lib = lib("runtime.jar", "mpj.jar");

        FMPJUsageException e = assertThrows(FMPJUsageException.class, () -> FMPJClassPath.requireDevice(lib, "niodev"));

        assertTrue(e.getMessage().contains("no device"), e.getMessage());
    }
}
