package es.udc.gac.fastmpj.xxdev;

import es.udc.gac.fastmpj.xxdev.mxdev.MXDevice;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class MxDefaultsTest
{
    @Test
    void theJarHasTheDefaultsOfTheDevice()
    {
        assertNotNull(ConfigFile.load(MXDevice.class, "mxdev.properties", null));
    }
}
