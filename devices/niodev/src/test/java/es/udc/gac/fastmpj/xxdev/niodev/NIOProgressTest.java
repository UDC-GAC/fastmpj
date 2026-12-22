package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import es.udc.gac.fastmpj.xxdev.XxDevException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The progress driver: the thread that waits for a request reads the messages itself (see NIOProgress). The test uses a real Selector and a real pair of
 * sockets on the loopback; only the processing of the messages is replaced: each byte that arrives completes the oldest pending request. The thread that
 * reads is recorded, so the tests can tell who did the work.
 */
@Timeout(120)
class NIOProgressTest
{
    private Selector selector;
    private ServerSocketChannel server;
    private SocketChannel writer;
    private SocketChannel reader;
    private NIOSelectorThread background;
    private final ConcurrentLinkedQueue<NIORequest> pending = new ConcurrentLinkedQueue<>();
    private final List<Thread> processedBy = Collections.synchronizedList(new ArrayList<>());
    /* The requests that the processor of installCompleteById() completes: the byte that arrives is the key */
    private final Map<Integer, NIORecvRequest> byId = new ConcurrentHashMap<>();
    private final AtomicInteger inProcessor = new AtomicInteger();
    private final AtomicInteger maxInProcessor = new AtomicInteger();
    private final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
    /* The threads that the test started: tearDown waits for them before it restores the handler of failures, or a thread that a failing test left blocked would end the JVM of the tests */
    private final List<Thread> started = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() throws IOException
    {
        NIOProgress.reset();
        NIODeviceUtil.SPIN_NANOS = 0;
        selector = Selector.open();
        NIODevice.selector = selector;

        server = ServerSocketChannel.open();
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        writer = SocketChannel.open(server.getLocalAddress());
        reader = server.accept();
        reader.configureBlocking(false);
        reader.register(selector, SelectionKey.OP_READ);

        NIOProgress.onFailure = failures::add;
        NIOProgress.processor = scratch ->
        {
            Iterator<SelectionKey> keys = selector.selectedKeys().iterator();

            while(keys.hasNext())
            {
                SelectionKey key = keys.next();
                keys.remove();
                ByteBuffer bytes = ByteBuffer.allocate(64);
                int n = ((SocketChannel) key.channel()).read(bytes);

                for(int i = 0; i < n; i++)
                {
                    processedBy.add(Thread.currentThread());
                    NIORequest request = pending.poll();

                    if(request != null)
                        request.notifyMe();
                }
            }
        };
    }

    @AfterEach
    void tearDown() throws Exception
    {
        stopBackground();
        NIOProgress.shutdown();

        for(Thread thread : new ArrayList<>(started))
            thread.join(5_000);

        writer.close();
        reader.close();
        server.close();
        selector.close();
        NIODevice.selector = null;
        NIODeviceUtil.SPIN_NANOS = 0;
        NIOProgress.reset();
    }

    private void startBackground()
    {
        background = new NIOSelectorThread();
        background.setDaemon(true);
        background.start();
    }

    private void stopBackground() throws InterruptedException
    {
        if(background != null)
        {
            NIOProgress.shutdown();
            background.stopThread();
            selector.wakeup();
            background.join(10_000);
            assertFalse(background.isAlive(), "the selector thread stops");
            background = null;
        }
    }

    private void send() throws IOException
    {
        writer.write(ByteBuffer.wrap(new byte[] {1}));
    }

    private NIORecvRequest newRequest()
    {
        NIORecvRequest request = new NIORecvRequest(0, 1, 7, 3, 0, NIODeviceUtil.EAGER_MESSAGE);
        pending.add(request);
        return request;
    }

    private Thread waiter(NIORequest request, AtomicReference<Throwable> error)
    {
        Thread thread = new Thread(() ->
        {
            try
            {
                request.iwait();
            }
            catch(Throwable t)
            {
                error.set(t);
            }
        }, "waiter");
        thread.setDaemon(true);
        started.add(thread);
        thread.start();
        return thread;
    }

    /** Waits until the thread is the driver: it holds the lock, so the selector thread, if it was in select(), has been evicted. */
    private static void awaitDriver(Thread thread) throws InterruptedException
    {
        long deadline = System.nanoTime() + 10_000_000_000L;

        while(NIOProgress.driverThread() != thread)
        {
            assertTrue(System.nanoTime() < deadline, "the thread " + thread.getName() + " became the driver");
            Thread.sleep(1);
        }
    }

    /** Waits until the thread is blocked or waiting, whatever the reason. */
    private static void awaitBlocked(Thread thread) throws InterruptedException
    {
        long deadline = System.nanoTime() + 10_000_000_000L;

        while(thread.getState() == Thread.State.RUNNABLE || thread.getState() == Thread.State.NEW)
        {
            assertTrue(System.nanoTime() < deadline, "the thread " + thread.getName() + " is blocked");
            Thread.sleep(1);
        }
    }

    /** A thread that waits for the request, once it is driving. */
    private Thread driver(NIORequest request, AtomicReference<Throwable> error) throws InterruptedException
    {
        Thread thread = waiter(request, error);
        awaitDriver(thread);
        return thread;
    }

    /**
     * Replaces the processor by one that completes the request whose key is the byte that arrives (so the requests of several threads complete in any
     * order, and the thread that reads is rarely the one whose request completes) and counts how many threads are inside at once: the lock of the
     * progress exists so that it is never more than one.
     */
    private void installCompleteById()
    {
        NIOProgress.processor = scratch ->
        {
            maxInProcessor.accumulateAndGet(inProcessor.incrementAndGet(), Math::max);

            try
            {
                Iterator<SelectionKey> keys = selector.selectedKeys().iterator();

                while(keys.hasNext())
                {
                    SelectionKey key = keys.next();
                    keys.remove();
                    ByteBuffer bytes = ByteBuffer.allocate(64);
                    int n = ((SocketChannel) key.channel()).read(bytes);

                    for(int i = 0; i < n; i++)
                    {
                        NIORecvRequest request = byId.get((int) bytes.get(i));

                        if(request != null)
                            request.notifyMe();
                    }
                }
            }
            finally
            {
                inProcessor.decrementAndGet();
            }
        };
    }

    private void send(int id) throws IOException
    {
        writer.write(ByteBuffer.wrap(new byte[] {(byte) id}));
    }

    private NIORecvRequest newRequest(int id)
    {
        NIORecvRequest request = new NIORecvRequest(0, 1, 7, 3, 0, NIODeviceUtil.EAGER_MESSAGE);
        byId.put(id, request);
        return request;
    }

    private List<Integer> shuffled(int n, long seed)
    {
        List<Integer> ids = new ArrayList<>();

        for(int i = 0; i < n; i++)
            ids.add(i);

        Collections.shuffle(ids, new Random(seed));
        return ids;
    }

    private void joinAll(List<Thread> threads, String what) throws InterruptedException
    {
        for(Thread thread : threads)
        {
            thread.join(20_000);
            assertFalse(thread.isAlive(), what);
        }
    }

    /**
     * Several threads wait at the same time, each for a request of its own, while the selector thread and two threads that only poll (itest) compete for
     * the network. The requests complete in a random order, so the thread that is driving finishes the request of another one and has to leave the role to a
     * thread that is waiting on the monitor of its request, again and again. Nobody may be left waiting, and never two threads read at once.
     */
    private void manyThreadsWait(boolean withSelectorThread, long seed) throws Exception
    {
        if(withSelectorThread)
            startBackground();

        installCompleteById();
        final int n = 8;
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean stop = new AtomicBoolean();
        List<Thread> waiters = new ArrayList<>();
        List<Thread> pollers = new ArrayList<>();
        NIORecvRequest never = newRequest(100);

        for(int i = 0; i < 2; i++)
        {
            Thread poller = new Thread(() ->
            {
                while(!stop.get())
                {
                    never.itest();
                    Thread.onSpinWait();
                }
            }, "poller-" + i);
            poller.setDaemon(true);
            started.add(poller);
            pollers.add(poller);
            poller.start();
        }

        for(int i = 0; i < n; i++)
            waiters.add(waiter(newRequest(i), error));

        Random random = new Random(seed);

        for(int id : shuffled(n, seed))
        {
            send(id);

            if(random.nextInt(3) == 0)
                Thread.sleep(random.nextInt(3));
        }

        joinAll(waiters, "every thread that waited got its request");
        stop.set(true);
        joinAll(pollers, "the pollers stop");

        assertNull(error.get());
        assertTrue(failures.isEmpty(), "no failure: " + failures);
        assertEquals(1, maxInProcessor.get(), "the messages are processed by one thread at a time");
    }

    @Test
    void manyThreadsThatWaitCompleteInAnyOrderWhileOthersPoll() throws Exception
    {
        manyThreadsWait(true, 11);
    }

    @Test
    void manyThreadsThatWaitCompleteInAnyOrderWithoutASelectorThread() throws Exception
    {
        manyThreadsWait(false, 12);
    }

    @Test
    void manyThreadsThatWaitCompleteInAnyOrderWhileTheDriverSpins() throws Exception
    {
        NIODeviceUtil.SPIN_NANOS = 200_000L; /* the driver polls with selectNow() before it blocks */
        manyThreadsWait(true, 13);
    }

    @Test
    void aWaitingThreadTakesTheRoleOverFromAFinishingDriverOneAtATime() throws Exception
    {
        /* No selector thread: only the hand over keeps the threads that wait on the monitors going */
        installCompleteById();
        final int n = 6;
        AtomicReference<Throwable> error = new AtomicReference<>();
        List<Thread> waiters = new ArrayList<>();

        for(int i = 0; i < n; i++)
            waiters.add(waiter(newRequest(i), error));

        /* One of them drives (a thread in select() is RUNNABLE for the JVM); the rest wait on the monitors of their requests */
        long deadline = System.nanoTime() + 10_000_000_000L;

        while(NIOProgress.driverThread() == null)
        {
            assertTrue(System.nanoTime() < deadline, "one of the threads became the driver");
            Thread.sleep(1);
        }

        for(Thread thread : waiters)
            if(thread != NIOProgress.driverThread())
                awaitBlocked(thread);

        for(int round = 0; round < 3; round++)
            for(int id : shuffled(n, 5 + round))
            {
                if(!waiters.get(id).isAlive())
                    continue;

                send(id);
                waiters.get(id).join(10_000);
                assertFalse(waiters.get(id).isAlive(), "the thread of the request " + id + " completed (round " + round + ")");
            }

        assertNull(error.get());
        assertEquals(1, maxInProcessor.get());
    }

    @Test
    void aDriverThatSpinsLeavesAsSoonAsItsRequestCompletesInTheSpin() throws Exception
    {
        /* The message arrives while the driver spins; if it then blocked in select() it would wait for a message that never comes */
        NIODeviceUtil.SPIN_NANOS = 5_000_000_000L;
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread waiter = driver(newRequest(), error);

        send();
        waiter.join(2_500);

        assertFalse(waiter.isAlive(), "iwait() returned when the request completed in the spin");
        assertNull(error.get());
        assertEquals(List.of(waiter), processedBy);
    }

    @Test
    void aRequestThatAnotherThreadCompletesWakesUpTheDriver() throws Exception
    {
        /* Nothing arrives from the network: the request is completed by a thread that is not the driver (the selector thread of a real device, a self send) */
        AtomicReference<Throwable> error = new AtomicReference<>();
        NIORecvRequest request = newRequest();
        Thread waiter = driver(request, error);

        request.notifyMe();
        waiter.join(5_000);

        assertFalse(waiter.isAlive(), "the driver that was blocked in select() noticed that its request had completed");
        assertNull(error.get());
    }

    @Test
    void theThreadThatWaitsReadsTheMessageItself() throws Exception
    {
        startBackground();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread waiter = driver(newRequest(), error);

        send();
        waiter.join(10_000);

        assertFalse(waiter.isAlive(), "iwait() returned");
        assertNull(error.get());
        assertEquals(List.of(waiter), processedBy, "the message was read by the waiting thread, not by the selector thread");
    }

    @Test
    void theSelectorThreadStaysOutOfTheWayWhileDriversFollowOneAnother() throws Exception
    {
        /* A window that no pause of a slow or busy machine can end: the selector thread must not go back to select() between two drivers */
        NIOProgress.parkNanos = 5_000_000_000L;
        startBackground();
        AtomicReference<Throwable> error = new AtomicReference<>();
        long roundsAfterTheFirst = 0;

        for(int i = 0; i < 100; i++)
        {
            Thread waiter = driver(newRequest(), error);
            send();
            waiter.join(10_000);
            assertFalse(waiter.isAlive(), "iwait() returned in round " + i);

            if(i == 0)
                roundsAfterTheFirst = NIOProgress.backgroundRounds; /* it was in select() when the first driver came, and evicted */
        }

        assertNull(error.get());
        assertEquals(roundsAfterTheFirst, NIOProgress.backgroundRounds, "the selector thread went back to select() between drivers");
        assertTrue(processedBy.stream().noneMatch(t -> t == background), "the selector thread read a message");
    }

    @Test
    void aDriverThatArrivesWhenTheWindowOfThePreviousOneEndsStillEvictsTheSelectorThread() throws Exception
    {
        NIOProgress.parkNanos = 3_000_000L;
        startBackground();
        Random random = new Random(42);
        AtomicReference<Throwable> error = new AtomicReference<>();

        for(int i = 0; i < 60; i++)
        {
            /* A driver that leaves keeps the selector thread out of select() for a while; the next one comes around the end of that window */
            Thread previous = driver(newRequest(), error);
            send();
            previous.join(10_000);
            long pause = 1_000_000L + random.nextInt(5_000_000); /* before and after the end of the window of 3 ms */
            Thread.sleep(pause / 1_000_000L, (int) (pause % 1_000_000L));

            processedBy.clear();
            Thread waiter = waiter(newRequest(), error);
            awaitDriver(waiter); /* if the selector thread is in select() the waiter has to evict it to get here */
            send();
            waiter.join(10_000);

            assertFalse(waiter.isAlive(), "iwait() returned in round " + i);
            assertEquals(List.of(waiter), processedBy, "the waiter, not the selector thread, read the message in round " + i);
        }

        assertNull(error.get());
    }

    @Test
    void twoThreadsThatWaitAtTheSameTimeBothComplete() throws Exception
    {
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread firstWaiter = driver(newRequest(), error);
        Thread secondWaiter = waiter(newRequest(), error);
        awaitBlocked(secondWaiter); /* another thread drives: it waits on the monitor of its request */

        send();
        firstWaiter.join(5_000);
        assertFalse(firstWaiter.isAlive(), "the first waiter completed");

        processedBy.clear();
        send();
        secondWaiter.join(5_000);

        assertFalse(secondWaiter.isAlive(), "the second waiter completed without a selector thread: it took the role over");
        assertNull(error.get());
        assertEquals(List.of(secondWaiter), processedBy);
    }

    @Test
    void itestMakesProgressRightAfterADriverLeft() throws Exception
    {
        NIOProgress.parkNanos = 5_000_000_000L; /* the selector thread stays parked for the whole test after the first driver leaves */
        startBackground();
        Thread main = Thread.currentThread();
        AtomicReference<Throwable> error = new AtomicReference<>();

        for(int i = 0; i < 30; i++)
        {
            Thread first = driver(newRequest(), error);
            send();
            first.join(10_000); /* a driver that leaves */

            processedBy.clear();
            NIORecvRequest second = newRequest();
            send();
            long deadline = System.nanoTime() + 3_000_000_000L;

            while(!second.isCompleted())
            {
                second.itest();
                assertTrue(System.nanoTime() < deadline, "itest() completed the request in round " + i);
            }

            assertEquals(List.of(main), processedBy, "itest() read the message itself in round " + i);
        }

        assertNull(error.get());
    }

    @Test
    void finishWakesUpAThreadThatIsDriving() throws Exception
    {
        startBackground();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread waiter = driver(newRequest(), error);

        NIOProgress.shutdown();
        waiter.join(5_000);

        assertFalse(waiter.isAlive(), "the thread that drives leaves when the device finishes");
        assertInstanceOf(XxDevException.class, error.get());
        assertTrue(failures.isEmpty(), "leaving at the end is not a failure of the rank");
    }

    @Test
    void aFailureWhileDrivingAbortsTheRank() throws Exception
    {
        IOException boom = new IOException("boom");
        NIOProgress.processor = scratch ->
        {
            selector.selectedKeys().clear();
            throw boom;
        };

        NIORecvRequest request = newRequest();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread waiter = waiter(request, error);
        send();
        waiter.join(5_000);

        assertFalse(waiter.isAlive());
        assertEquals(List.of(boom), failures, "the failure reached the handler that aborts the rank");
        assertInstanceOf(XxDevException.class, error.get());
    }
}
