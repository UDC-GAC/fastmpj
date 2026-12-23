package es.udc.gac.fastmpj.xxdev;

import java.util.Map;

import es.udc.gac.fastmpj.xxdev.niodev.NIODevice;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class NioDefaultsTest
{
    @Test
    void withoutAnInstallationTheDefaultsOfTheJarApply()
    {
        Map<String, String> values = ConfigFile.load(NIODevice.class, "niodev.properties", null);

        assertEquals("0", values.get("SO_SNDBUF"), "the buffers are left to the operating system unless the user asks for a size");
        assertEquals("0", values.get("SO_RCVBUF"));
        assertEquals("300", values.get("CONNECT_TIMEOUT"));
        assertEquals("0", values.get("SPIN_TIME_US"), "polling is off unless the user asks for it");
    }

    @Test
    void theDeviceInitializesWithoutAnInstallation() throws ClassNotFoundException
    {
        // Before, FMPJ_HOME was required by the static initializers of the classes that read configuration
        assumeTrue(System.getenv("FMPJ_HOME") == null, "FMPJ_HOME is set in the environment of the build");

        Class.forName("es.udc.gac.fastmpj.xxdev.niodev.NIODevice");
    }
}
