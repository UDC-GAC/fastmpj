package es.udc.gac.fastmpj.xxdev.niodev;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * With the progress driver off, iwait() polls for SPIN_NANOS before it blocks. A polling thread stays RUNNABLE; a blocked one is WAITING, so the state
 * tells them apart. (With the driver on, the waiting thread reads the sockets itself: see NIOProgressTest.)
 */
class NIOSpinWaitTest
{
    private static final long SECOND = 1_000_000_000L;

    @BeforeEach
    void driverOff()
    {
        NIOProgress.reset();
        NIOProgress.ENABLED = false;
    }

    @AfterEach
    void restoreDefault()
    {
        NIODeviceUtil.SPIN_NANOS = 0;
        NIOProgress.reset();
    }

    private static Thread.State stateWhileWaiting(long spinNanos) throws InterruptedException
    {
        NIODeviceUtil.SPIN_NANOS = spinNanos;
        NIORecvRequest request = new NIORecvRequest(0, 1, 7, 3, 0, NIODeviceUtil.EAGER_MESSAGE);
        Thread waiter = new Thread(request::iwait, "spin-wait-test");
        waiter.start();

        Thread.sleep(200);
        Thread.State state = waiter.getState();

        request.notifyMe();
        waiter.join(10_000);
        assertTrue(!waiter.isAlive(), "iwait() returned after the request completed");
        return state;
    }

    @Test
    void withoutPollingTheThreadBlocks() throws InterruptedException
    {
        assertEquals(Thread.State.WAITING, stateWhileWaiting(0));
    }

    @Test
    void withPollingTheThreadStaysAwakeUntilTheTimeIsOver() throws InterruptedException
    {
        assertEquals(Thread.State.RUNNABLE, stateWhileWaiting(5 * SECOND));
    }

    @Test
    void afterThePollingTimeTheThreadBlocks() throws InterruptedException
    {
        assertEquals(Thread.State.WAITING, stateWhileWaiting(20_000_000L /* 20 ms, over before the 200 ms of the check */));
    }

    @Test
    void aRequestThatIsAlreadyCompleteReturnsAtOnce()
    {
        NIODeviceUtil.SPIN_NANOS = 5 * SECOND;
        NIORecvRequest request = new NIORecvRequest(0, 1, 7, 3, 0, NIODeviceUtil.EAGER_MESSAGE);
        request.notifyMe();

        long start = System.nanoTime();
        request.iwait();

        assertTrue(System.nanoTime() - start < SECOND, "no polling when there is nothing to wait for");
    }
}
