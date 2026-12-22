package es.udc.gac.fastmpj.xxdev.ugnidev;

import es.udc.gac.fastmpj.xxdev.Device;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The transport of the device (uGNI) uses the memory of a non-blocking operation after the call returns, so the device must say that it copies the data of its non-blocking calls (it overrides {@link Device#copiesNonBlockingSend(int)}, which is false by default), and the collectives choose their schedules by it. The class literal does not initialize the class, so the native library is not needed to look at the method.
 */
class UGNIDeviceCopiesNonBlockingDataTest
{
    @Test
    void theDeviceDeclaresThatItCopies() throws NoSuchMethodException
    {
        assertEquals(UGNIDevice.class, UGNIDevice.class.getMethod("copiesNonBlockingSend", int.class).getDeclaringClass());
    }
}
