package es.udc.gac.fastmpj.xxdev;

/**
 * How {@link Device#newInstance(String)} finds a device: every device declares one provider in
 * {@code META-INF/services/es.udc.gac.fastmpj.xxdev.DeviceProvider} (see {@link java.util.ServiceLoader}), so the
 * base of xxdev does not name any device and a device is there only when its jar is in the class path of the rank.
 * A provider must have a public constructor without arguments, and it must not load the classes of its device
 * (or its native library) before {@link #create()}: all the providers of the class path are instantiated to find one.
 */
public interface DeviceProvider
{
    /** The name that selects the device, e.g. {@code niodev} (the {@code -dev} option of the runtime). */
    String name();

    /** A new device, not initialized yet. */
    Device create();
}
