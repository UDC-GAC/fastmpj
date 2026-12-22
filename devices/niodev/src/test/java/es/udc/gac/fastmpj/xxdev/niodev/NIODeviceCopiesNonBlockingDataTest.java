package es.udc.gac.fastmpj.xxdev.niodev;

import es.udc.gac.fastmpj.xxdev.Device;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * niodev uses the array of Java directly and the overlap of its non-blocking sends is what pays, so it keeps the default (false) of {@link Device#copiesNonBlockingSend(int)}: if it overrode it the collectives would give up that overlap (measured: Alltoallv with 4 processes 35 to 40 percent slower). The class literal does not initialize the class, so the native library is not needed to look at the method.
 */
class NIODeviceCopiesNonBlockingDataTest
{
    @Test
    void theDeviceKeepsTheDefaultBecauseItDoesNotCopy() throws NoSuchMethodException
    {
        assertEquals(Device.class, NIODevice.class.getMethod("copiesNonBlockingSend", int.class).getDeclaringClass());
    }
}
