package es.udc.gac.fastmpj.xxdev.mxdev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code mxdev}. */
public final class MXDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "mxdev";
    }

    @Override
    public Device create()
    {
        return MXDevice.createDevice();
    }
}
