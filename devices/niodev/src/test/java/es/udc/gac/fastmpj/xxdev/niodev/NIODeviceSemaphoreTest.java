package es.udc.gac.fastmpj.xxdev.niodev;

import java.util.LinkedList;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The semaphore that protects the queues of the device is released whatever happens while it is held: if a send, a receive or a probe
 * that fails (a connection that breaks while the rendezvous start is written, for example) kept it, every later call of the process
 * would wait for it forever instead of reporting an error. The failure is a queue that throws, which stands for any exception raised
 * in the critical region.
 */
class NIODeviceSemaphoreTest
{
    private static final class QueueThatFails<T> extends LinkedList<T>
    {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean add(T element)
        {
            throw new IllegalStateException("the queue fails");
        }

        @Override
        public int indexOf(Object element)
        {
            throw new IllegalStateException("the queue fails");
        }
    }

    private final Device device = NIODevice.createDevice();
    private final ProcessID peer = new ProcessID(1);

    private int myRank;
    private int psl;
    private List<NIORecvRequest> arrived;
    private List<NIOSendRequest> postedSends;

    @BeforeEach
    void saveTheState()
    {
        myRank = NIODevice.myRank;
        psl = NIODevice.psl;
        arrived = NIODevice.arrivedReceiveQueue;
        postedSends = NIODevice.postedSendRendezvousQueue;

        NIODevice.myRank = 0;
        NIODevice.psl = 10;
    }

    @AfterEach
    void putBackTheState()
    {
        NIODevice.myRank = myRank;
        NIODevice.psl = psl;
        NIODevice.arrivedReceiveQueue = arrived;
        NIODevice.postedSendRendezvousQueue = postedSends;

        // Whatever a test left, the next one starts with the semaphore free
        NIODevice.semaphore.drainPermits();
        NIODevice.semaphore.release();
    }

    private static void assertFree()
    {
        assertTrue(NIODevice.semaphore.tryAcquire(), "the semaphore of the device is still held after the failure");
        NIODevice.semaphore.release();
    }

    @Test
    void aRendezvousSendThatFailsReleasesTheSemaphore()
    {
        NIODevice.postedSendRendezvousQueue = new QueueThatFails<>();

        assertThrows(IllegalStateException.class, () -> device.isend(new int[100], 0, 100, peer, 1, 0));
        assertFree();
    }

    @Test
    void aSynchronousSendThatFailsReleasesTheSemaphore()
    {
        NIODevice.postedSendRendezvousQueue = new QueueThatFails<>();

        assertThrows(IllegalStateException.class, () -> device.issend(new int[1], 0, 1, peer, 1, 0));
        assertFree();
    }

    @Test
    void aReceiveThatFailsReleasesTheSemaphore()
    {
        NIODevice.arrivedReceiveQueue = new QueueThatFails<>();

        assertThrows(IllegalStateException.class, () -> device.irecv(new int[1], 0, 1, peer, 1, 0, null));
        assertFree();
    }

    @Test
    void aProbeThatFailsReleasesTheSemaphore()
    {
        NIODevice.arrivedReceiveQueue = new QueueThatFails<>();

        assertThrows(IllegalStateException.class, () -> device.iprobe(peer, 1, 0));
        assertFree();
    }

    @Test
    void theSemaphoreIsReleasedAfterACallThatWorks() throws Exception
    {
        device.iprobe(peer, 1, 0);
        assertFree();

        device.irecv(new int[1], 0, 1, peer, 1, 0, null);
        assertFree();
    }
}
