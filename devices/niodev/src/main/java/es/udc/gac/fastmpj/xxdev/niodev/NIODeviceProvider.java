package es.udc.gac.fastmpj.xxdev.niodev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code niodev}. */
public final class NIODeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "niodev";
    }

    @Override
    public Device create()
    {
        return NIODevice.createDevice();
    }
}
