package es.udc.gac.fastmpj.xxdev.niodev;

import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The threads that send the data of the rendezvous messages.
 * <p>
 * The data cannot be sent by the selector thread: the channels that write are blocking, so a selector stuck in a write could not read, and two ranks that
 * send large messages to each other at the same time would block for ever. Before, every message created a new thread; now the threads are reused. The pool
 * has no limit of threads on purpose: each send may block for as long as the peer takes to read it, and a bounded pool could keep a send waiting behind
 * others that wait for it. A thread that has no work for {@value #KEEP_ALIVE_SECONDS} seconds ends.
 */
class NIORendezvousSenders
{
    private static final long KEEP_ALIVE_SECONDS = 30;

    private static final AtomicInteger COUNTER = new AtomicInteger();

    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(0, Integer.MAX_VALUE, KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new SynchronousQueue<>(),
            NIORendezvousSenders::newThread);

    static Thread newThread(Runnable task)
    {
        Thread thread = new Thread(task, "niodev-rendezvous-" + COUNTER.incrementAndGet());
        thread.setDaemon(true);
        thread.setUncaughtExceptionHandler(new NIOThreadFailureHandler());
        return thread;
    }

    /** Sends the data of the rendezvous message of {@code sendRequest} in a thread of the pool. */
    void send(NIOSendRequest sendRequest, int indexReceiveMap)
    {
        pool.execute(() -> NIODeviceUtil.sendRendezvousData(sendRequest, indexReceiveMap));
    }

    /** Runs a task in a thread of the pool. */
    void execute(Runnable task)
    {
        pool.execute(task);
    }

    /** The sends that are under way finish; no new ones are accepted. */
    void shutdown()
    {
        pool.shutdown();
    }
}
