package es.udc.gac.fastmpj.xxdev.niodev;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pool of rendezvous buffers is used at the same time by the selector thread and by one thread per rendezvous transfer
 * (a test that starts two large Isend hangs with -np 6 about once in a hundred runs when the pool is not thread safe).
 * The pool is static, so the buffers that a test leaves in it stay for the next one.
 */
class NIOByteBufferPoolTest
{
    private static final int THREADS = 8;

    @Test
    void aReturnedBufferIsGivenAgain()
    {
        ByteBuffer first = NIOByteBufferPool.getByteBufferFromPool(1000);
        NIOByteBufferPool.putByteBufferInPool(first);
        ByteBuffer second = NIOByteBufferPool.getByteBufferFromPool(1000);

        assertSame(first, second);
        NIOByteBufferPool.putByteBufferInPool(second);
    }

    @Test
    void aBufferThatIsInUseIsNotGivenToAnotherRequest()
    {
        ByteBuffer first = NIOByteBufferPool.getByteBufferFromPool(1000);
        ByteBuffer second = NIOByteBufferPool.getByteBufferFromPool(1000);

        assertNotSame(first, second);
        NIOByteBufferPool.putByteBufferInPool(first);
        NIOByteBufferPool.putByteBufferInPool(second);
    }

    @Test
    void theBufferIsBigEnoughAndEmpty()
    {
        ByteBuffer small = NIOByteBufferPool.getByteBufferFromPool(10);
        small.position(5);
        NIOByteBufferPool.putByteBufferInPool(small);

        int size = 3 * 1024 * 1024;
        ByteBuffer big = NIOByteBufferPool.getByteBufferFromPool(size);

        assertTrue(big.capacity() >= size, "capacity " + big.capacity());
        assertEquals(0, big.position());
        assertEquals(big.capacity(), big.limit());
        NIOByteBufferPool.putByteBufferInPool(big);
    }

    /**
     * Every round asks for buffers bigger than any that the pool has, so that the pool has to grow while all the threads
     * ask for buffers. No buffer may be given to two threads at the same time and nothing may fail.
     */
    @Test
    @Timeout(120)
    void threadsThatAskForAndReturnBuffersAtTheSameTimeNeverShareOne() throws Exception
    {
        Set<ByteBuffer> inUse = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);

        try
        {
            for(int round = 1; round <= 12; round++)
            {
                int size = round * 128 * 1024;
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> done = new ArrayList<>();

                for(int t = 0; t < THREADS; t++)
                {
                    byte mark = (byte) (t + 1);

                    done.add(executor.submit(() -> {
                        start.await();

                        for(int i = 0; i < 20; i++)
                        {
                            ByteBuffer buffer = NIOByteBufferPool.getByteBufferFromPool(size);

                            assertTrue(inUse.add(buffer), "a buffer was given to two threads at the same time");
                            assertTrue(buffer.capacity() >= size, "capacity " + buffer.capacity());

                            buffer.put(0, mark).put(size - 1, mark);
                            Thread.yield();
                            assertEquals(mark, buffer.get(0), "another thread wrote in a buffer in use");
                            assertEquals(mark, buffer.get(size - 1), "another thread wrote in a buffer in use");

                            inUse.remove(buffer);
                            NIOByteBufferPool.putByteBufferInPool(buffer);
                        }

                        return null;
                    }));
                }

                start.countDown();

                for(Future<?> f : done)
                    f.get(60, TimeUnit.SECONDS);
            }
        }
        finally
        {
            executor.shutdownNow();
        }
    }
}
