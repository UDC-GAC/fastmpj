package es.udc.gac.fastmpj.xxdev.mxmdev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code mxmdev}. */
public final class MXMDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "mxmdev";
    }

    @Override
    public Device create()
    {
        return MXMDevice.createDevice();
    }
}
