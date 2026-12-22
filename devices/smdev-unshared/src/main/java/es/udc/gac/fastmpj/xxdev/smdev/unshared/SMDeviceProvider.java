package es.udc.gac.fastmpj.xxdev.smdev.unshared;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code smdev}. */
public final class SMDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "smdev";
    }

    @Override
    public Device create()
    {
        return SMDevice.createDevice();
    }
}
