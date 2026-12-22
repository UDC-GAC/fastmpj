package es.udc.gac.fastmpj.xxdev.ugnidev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code ugnidev}. */
public final class UGNIDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "ugnidev";
    }

    @Override
    public Device create()
    {
        return UGNIDevice.createDevice();
    }
}
