package es.udc.gac.fastmpj.xxdev.ibvdev;

import es.udc.gac.fastmpj.xxdev.Device;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IBVX sends a message of up to the rendezvous threshold, the limit included, with the eager protocol: the data are copied to a registered buffer, the send
 * is posted and it is complete at once, without waiting for the receive (IBV_Isend in native/ibvx/src/ibvx.c). Above it the sender waits for the receiver.
 * The collectives rely on that to send first and receive afterwards (Alltoall) only where it cannot deadlock, so the answer of the device has to be right at the
 * limit. The class literal does not initialize IBVDevice, so the native library is not needed.
 */
class IBVProtocolTest
{
    @Test
    void aMessageOfUpToTheThresholdIsEagerAndOneByteMoreIsNot()
    {
        assertTrue(IBVProtocol.isEager(0, 65536));
        assertTrue(IBVProtocol.isEager(1, 65536));
        assertTrue(IBVProtocol.isEager(65535, 65536));
        assertTrue(IBVProtocol.isEager(65536, 65536));
        assertFalse(IBVProtocol.isEager(65537, 65536));
        assertFalse(IBVProtocol.isEager(Integer.MAX_VALUE, 65536));
    }

    @Test
    void theLimitsOfTheRangeBehaveTheSame()
    {
        assertTrue(IBVProtocol.isEager(IBVDevice.RNDV_THRESHOLD_MIN, IBVDevice.RNDV_THRESHOLD_MIN));
        assertFalse(IBVProtocol.isEager(IBVDevice.RNDV_THRESHOLD_MIN + 1, IBVDevice.RNDV_THRESHOLD_MIN));
        assertTrue(IBVProtocol.isEager(IBVDevice.RNDV_THRESHOLD_MAX, IBVDevice.RNDV_THRESHOLD_MAX));
        assertFalse(IBVProtocol.isEager(IBVDevice.RNDV_THRESHOLD_MAX + 1, IBVDevice.RNDV_THRESHOLD_MAX));
    }

    @Test
    void theDeviceAnswersTheQuestionsOfTheCollectives() throws NoSuchMethodException
    {
        assertEquals(IBVDevice.class, IBVDevice.class.getMethod("sendCompletesBeforeReceive", int.class).getDeclaringClass());
        assertEquals(IBVDevice.class, IBVDevice.class.getMethod("copiesNonBlockingSend", int.class).getDeclaringClass());
        assertEquals(Device.class, Device.class.getMethod("sendCompletesBeforeReceive", int.class).getDeclaringClass());
    }
}
