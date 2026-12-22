package es.udc.gac.fastmpj.xxdev.niodev;

import es.udc.gac.fastmpj.xxdev.Device;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Requests that are equal must have the same hash code, as the contract of Object.hashCode() demands. */
class NIORequestEqualsHashCodeTest
{
    @Test
    void sendRequestsThatAreEqualHaveTheSameHashCode()
    {
        NIOSendRequest a = new NIOSendRequest(3, 7, 11);
        NIOSendRequest b = new NIOSendRequest(3, 7, 11);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void sendRequestsThatDifferAreNotEqual()
    {
        assertNotEquals(new NIOSendRequest(3, 7, 11), new NIOSendRequest(4, 7, 11));
    }

    @Test
    void receiveRequestsThatMatchThroughWildcardsHaveTheSameHashCode()
    {
        NIORecvRequest exact = new NIORecvRequest(3, 7, 11);
        NIORecvRequest anySource = new NIORecvRequest(Device.ANY_SOURCE, 7, 11);
        NIORecvRequest anyTag = new NIORecvRequest(3, Device.ANY_TAG, 11);

        assertEquals(exact, anySource);
        assertEquals(exact, anyTag);
        assertEquals(exact.hashCode(), anySource.hashCode());
        assertEquals(exact.hashCode(), anyTag.hashCode());
    }

    @Test
    void receiveRequestsOfAnotherContextAreNotEqual()
    {
        assertNotEquals(new NIORecvRequest(3, 7, 11), new NIORecvRequest(3, 7, 12));
    }
}
