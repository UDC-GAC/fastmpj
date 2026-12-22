package es.udc.gac.fastmpj.xxdev.niodev;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.channels.Selector;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The selector thread blocks in select() even when polling is on: only the thread of the user polls. A thread blocked in epoll_wait shows
 * RUNNABLE, so the state cannot tell them apart; the CPU time that the thread uses while the network is idle can.
 */
class NIOSelectorThreadBlocksTest
{
    private static final long SECOND = 1_000_000_000L;

    @AfterEach
    void restore()
    {
        NIODeviceUtil.SPIN_NANOS = 0;
        NIODevice.selector = null;
        NIOProgress.reset();
    }

    @Test
    void anIdleSelectorThreadUsesNoCpuEvenWithPollingOn() throws Exception
    {
        idleSelectorThreadUsesNoCpu(true);
    }

    @Test
    void anIdleSelectorThreadUsesNoCpuWithTheDriverOff() throws Exception
    {
        idleSelectorThreadUsesNoCpu(false);
    }

    private static void idleSelectorThreadUsesNoCpu(boolean driver) throws Exception
    {
        NIOProgress.reset();
        NIOProgress.ENABLED = driver;
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        NIODeviceUtil.SPIN_NANOS = 5 * SECOND;
        NIODevice.selector = Selector.open();
        NIOSelectorThread selectorThread = new NIOSelectorThread();
        selectorThread.setDaemon(true);
        selectorThread.start();

        try
        {
            Thread.sleep(100); /* let it reach select() */
            long before = threads.getThreadCpuTime(selectorThread.getId());
            Thread.sleep(500);
            long used = threads.getThreadCpuTime(selectorThread.getId()) - before;

            /* A polling thread would use about the 500 ms of the interval */
            assertTrue(used < 100_000_000L, "the selector thread used " + used / 1_000_000 + " ms of CPU in 500 ms of idle network");
        }
        finally
        {
            selectorThread.stopThread();
            NIODevice.selector.wakeup();
            selectorThread.join(10_000);
        }
    }
}
