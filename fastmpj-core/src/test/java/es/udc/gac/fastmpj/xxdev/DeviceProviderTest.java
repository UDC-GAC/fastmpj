package es.udc.gac.fastmpj.xxdev;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Device.newInstance finds the devices through the providers that the class path declares: the core names none of them. */
class DeviceProviderTest
{
    @Test
    void aDeclaredProviderCreatesItsDevice() throws Exception
    {
        Device device = Device.newInstance(TestDeviceProvider.NAME);

        assertEquals(TestDeviceProvider.NAME, device.getDeviceName());
    }

    @Test
    void everyCallCreatesANewDevice() throws Exception
    {
        assertNotSame(Device.newInstance(TestDeviceProvider.NAME), Device.newInstance(TestDeviceProvider.NAME));
    }

    @Test
    void anUnknownDeviceIsReportedWithTheNameAndTheAvailableOnes()
    {
        XxDevException e = assertThrows(XxDevException.class, () -> Device.newInstance("nodev"));

        assertTrue(e.getMessage().contains("<nodev>"), e.getMessage());
        assertTrue(e.getMessage().contains(TestDeviceProvider.NAME), e.getMessage());
    }

    @Test
    void theNameIsMatchedExactly()
    {
        assertThrows(XxDevException.class, () -> Device.newInstance(TestDeviceProvider.NAME.toUpperCase()));
        assertThrows(XxDevException.class, () -> Device.newInstance(""));
    }
}
