package es.udc.gac.fastmpj.xxdev.mpidev;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceProvider;

/** Declared in META-INF/services: it is how {@link Device#newInstance(String)} finds {@code mpidev}. */
public final class MPIDeviceProvider implements DeviceProvider
{
    @Override
    public String name()
    {
        return "mpidev";
    }

    @Override
    public Device create()
    {
        return MPIDevice.createDevice();
    }
}
