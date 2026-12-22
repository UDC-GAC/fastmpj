package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.channels.Selector;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * Decides which thread reads the sockets of the device.
 * <p>
 * Whoever holds {@link #lock} is the only thread that selects and processes the incoming messages. By default that is the selector thread, which holds it
 * while it blocks in {@code select()}. A thread that waits for a request in {@link NIORequest#iwait()} takes it away (it evicts the selector thread with
 * {@code Selector.wakeup()}) and drives the progress itself until its request completes: the message that it waits for is read and matched by the thread
 * that needs it, with one wake-up of a thread less than when the selector thread reads it and then wakes the waiting thread (about 10 us per message).
 * That is also what Open MPI does.
 * <p>
 * Rules:
 * <ul>
 * <li>Only one thread drives at a time ({@link #driverSlot}); any other thread that waits blocks on the monitor of its request, as when the driver is
 * off. When the driver leaves it hands the role over to one of them ({@link #handOver()}).</li>
 * <li>The selector thread never queues on the lock while a driver is expected, active or has just left ({@link #stickyUntil}): it parks with a timeout
 * without the lock, so that the unlock of a driver never has to wake it. It also keeps out of {@code select()}, so a {@code wakeup()} is only needed
 * when it is inside it ({@link #bgInSelect}, published before the other side is read on both sides).</li>
 * <li>{@code itest()} and {@code iprobe()} do not wait: they make a pass of progress with {@code selectNow()} if nobody else is selecting
 * ({@link #poll()}).</li>
 * <li>The static state that the processing of the messages uses ({@code NIODeviceUtil.header}, the buffer of the message type) belongs to whoever
 * holds the lock.</li>
 * <li>A failure while processing the incoming messages leaves the stream of a peer half read, so it aborts the rank like the failure of the selector
 * thread does ({@link NIOThreadFailureHandler}).</li>
 * </ul>
 */
final class NIOProgress
{
    private static final System.Logger LOG = System.getLogger(NIOProgress.class.getName());

    /** Reads and processes the messages of the keys that a select() has selected. */
    @FunctionalInterface
    interface KeyProcessor
    {
        void process(ByteBuffer messageTypeBuffer) throws IOException;
    }

    /** Whether the threads that wait drive the progress (niodev.properties, PROGRESS_DRIVER). When it is false only the selector thread reads. */
    static volatile boolean ENABLED = true;

    /** How long the selector thread keeps out of the way after a driver has left, and the timeout of the threads that wait. */
    static final long DEFAULT_PARK_NANOS = 300_000L;

    /** The value in use; the tests make it longer so that they do not depend on the speed of the machine. */
    static volatile long parkNanos = DEFAULT_PARK_NANOS;

    /** How many times the selector thread has blocked in select() (written by that thread only; the tests read it). */
    static volatile long backgroundRounds = 0L;

    /** Processes the selected keys; the tests replace it. */
    static volatile KeyProcessor processor = NIOSelectorThread::processSelectedKeys;

    /** What happens when the processing of the messages fails; the tests replace it. */
    static volatile Consumer<Throwable> onFailure = error -> new NIOThreadFailureHandler().uncaughtException(Thread.currentThread(), error);

    private static final ReentrantLock lock = new ReentrantLock();
    private static final AtomicBoolean driverSlot = new AtomicBoolean(false);
    /** Threads that are about to drive and have not got the lock yet. */
    private static final AtomicInteger waiting = new AtomicInteger();
    private static final ConcurrentLinkedQueue<NIORequest> monitorWaiters = new ConcurrentLinkedQueue<>();
    private static volatile long stickyUntil = 0L;
    private static volatile boolean bgInSelect = false;
    private static volatile Thread driverThread;
    private static volatile boolean shutdown = false;

    private NIOProgress()
    {}

    /** Back to the initial state (used by the tests and when the device starts). */
    static void reset()
    {
        ENABLED = true;
        shutdown = false;
        backgroundRounds = 0L;
        parkNanos = DEFAULT_PARK_NANOS;
        stickyUntil = 0L;
        bgInSelect = false;
        driverThread = null;
        driverSlot.set(false);
        waiting.set(0);
        monitorWaiters.clear();
        processor = NIOSelectorThread::processSelectedKeys;
        onFailure = error -> new NIOThreadFailureHandler().uncaughtException(Thread.currentThread(), error);

        while(lock.isLocked() && lock.isHeldByCurrentThread())
            lock.unlock();
    }

    /** The thread that holds the right to read the network as a driver, or null (the tests wait for it). */
    static Thread driverThread()
    {
        return driverThread;
    }

    /** The device finishes: no thread drives any more, and the one that does leaves. */
    static void shutdown()
    {
        shutdown = true;

        if(NIODevice.selector != null && NIODevice.selector.isOpen())
            NIODevice.selector.wakeup();
    }

    /** One round of the selector thread: waits for its turn, blocks in select() and processes what arrived. */
    static void backgroundRound(NIOSelectorThread thread, ByteBuffer messageTypeBuffer) throws IOException
    {
        if(!awaitTurn(thread))
            return;

        backgroundRounds++;

        try
        {
            try
            {
                NIODevice.selector.select();
            }
            finally
            {
                bgInSelect = false;
            }

            processor.process(messageTypeBuffer);
        }
        finally
        {
            lock.unlock();
        }
    }

    /**
     * Called by the selector thread without the lock. It parks (with a timeout, outside the queue of the lock) while a driver is on its way, is
     * active or has just left. Returns true with the lock held and bgInSelect set when the thread may block in select(), false when it has to stop.
     */
    private static boolean awaitTurn(NIOSelectorThread thread)
    {
        while(!thread.stopping())
        {
            if(waiting.get() > 0 || driverSlot.get())
            {
                LockSupport.parkNanos(parkNanos);
                continue;
            }

            long remaining = stickyUntil - System.nanoTime();

            if(remaining > 0)
            {
                LockSupport.parkNanos(remaining);
                continue;
            }

            lock.lock();

            if(waiting.get() == 0 && stickyUntil - System.nanoTime() <= 0)
            {
                bgInSelect = true;

                /* The other side of the handshake: a driver that arrived now has either seen bgInSelect or is seen here */
                if(waiting.get() == 0 && stickyUntil - System.nanoTime() <= 0)
                    return true;

                bgInSelect = false;
            }

            lock.unlock();
        }

        return false;
    }

    /**
     * Drives the progress until the request completes. Returns false, doing nothing, when another thread is driving: the caller then waits on the
     * monitor of its request. Returns true when it drove; the request is then complete.
     */
    static boolean drive(NIORequest request)
    {
        if(!driverSlot.compareAndSet(false, true))
            return false;

        try
        {
            waiting.incrementAndGet();

            if(bgInSelect)
                NIODevice.selector.wakeup();

            lock.lock();

            try
            {
                waiting.decrementAndGet();
                driverThread = Thread.currentThread();
                driveLoop(request);
            }
            finally
            {
                driverThread = null;
                stickyUntil = System.nanoTime() + parkNanos;
                lock.unlock();
            }
        }
        finally
        {
            driverSlot.set(false);
            handOver();
        }

        return true;
    }

    private static void driveLoop(NIORequest request)
    {
        final ByteBuffer messageTypeBuffer = NIOByteBufferPool.messageTypeBuffer();
        final long spinNanos = NIODeviceUtil.SPIN_NANOS;

        try
        {
            while(!request.isCompleted())
            {
                if(shutdown)
                    throw new XxDevException("Rank " + NIODevice.myRank + "->niodev finished while a request was waiting");

                if(spinNanos > 0)
                {
                    long deadline = System.nanoTime() + spinNanos;

                    while(!request.isCompleted() && System.nanoTime() - deadline < 0)
                    {
                        if(NIODevice.selector.selectNow() > 0)
                        {
                            processor.process(messageTypeBuffer);
                            deadline = System.nanoTime() + spinNanos;
                        }
                        else
                            Thread.onSpinWait();
                    }

                    if(request.isCompleted())
                        break;
                }

                NIODevice.selector.select();
                processor.process(messageTypeBuffer);
            }
        }
        catch(XxDevException e)
        {
            throw failed(e);
        }
        catch(IOException | RuntimeException e)
        {
            throw failed(e);
        }
    }

    /** A pass of progress for itest() and iprobe(), which do not wait: reads what has arrived if nobody else is selecting. */
    static void poll()
    {
        final Selector selector = NIODevice.selector;

        if(!ENABLED || shutdown || selector == null || !selector.isOpen() || driverSlot.get() || lock.isHeldByCurrentThread() || !lock.tryLock())
            return;

        try
        {
            stickyUntil = System.nanoTime() + parkNanos;

            if(selector.selectNow() > 0)
                processor.process(NIOByteBufferPool.messageTypeBuffer());
        }
        catch(IOException | RuntimeException e)
        {
            throw failed(e);
        }
        finally
        {
            lock.unlock();
        }
    }

    /** A request completed in a thread other than the driver: the driver may be blocked in select(). */
    static void completedElsewhere()
    {
        Thread driver = driverThread;

        if(ENABLED && driver != null && driver != Thread.currentThread())
            NIODevice.selector.wakeup();
    }

    /** A thread that waits on the monitor of its request (it is not the driver) registers so that a driver that leaves can hand the role over. */
    static void addMonitorWaiter(NIORequest request)
    {
        monitorWaiters.add(request);
    }

    static void removeMonitorWaiter(NIORequest request)
    {
        monitorWaiters.remove(request);
    }

    /** The driver leaves: one of the threads that wait on the monitor of their request takes over. */
    private static void handOver()
    {
        NIORequest request;

        while((request = monitorWaiters.poll()) != null)
        {
            if(!request.isCompleted())
            {
                request.takeOver();
                return;
            }
        }
    }

    /** The processing of the messages failed: during the shutdown the thread only gets the exception; otherwise the rank aborts. */
    private static XxDevException failed(Throwable error)
    {
        XxDevException exception = error instanceof XxDevException ? (XxDevException) error : new XxDevException(error);

        if(!shutdown)
        {
            LOG.log(Level.ERROR, "The processing of the messages failed in a thread that was waiting: rank=" + NIODevice.myRank, error);
            onFailure.accept(error);
        }

        return exception;
    }
}
