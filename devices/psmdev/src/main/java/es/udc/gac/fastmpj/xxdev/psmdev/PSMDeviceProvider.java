package es.udc.gac.fastmpj.xxdev.psmdev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code psmdev}. */
public final class PSMDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "psmdev";
    }

    @Override
    public Device create()
    {
        return PSMDevice.createDevice();
    }
}
