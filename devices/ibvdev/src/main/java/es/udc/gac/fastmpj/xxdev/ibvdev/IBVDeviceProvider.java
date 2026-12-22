package es.udc.gac.fastmpj.xxdev.ibvdev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code ibvdev}. */
public final class IBVDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "ibvdev";
    }

    @Override
    public Device create()
    {
        return IBVDevice.createDevice();
    }
}
