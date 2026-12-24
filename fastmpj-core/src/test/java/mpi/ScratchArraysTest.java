package mpi;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The temporary arrays of the collectives: who has one has it alone, and the memory that waits to be used again is limited. */
class ScratchArraysTest
{
    private static final int COUNT = 10_000;

    private final ScratchArrays arrays = new ScratchArrays(1 << 20);

    @Test
    void anArrayThatWasGivenBackIsUsedAgain() throws MPIException
    {
        Object first = arrays.take(MPI.INT, COUNT);
        arrays.give(first);
        assertSame(first, arrays.take(MPI.INT, COUNT));
    }

    @Test
    void theArrayHasRoomForTheItems() throws MPIException
    {
        assertTrue(((int[]) arrays.take(MPI.INT, COUNT)).length >= COUNT);
        assertTrue(((byte[]) arrays.take(MPI.BYTE, 3)).length >= 3);
        assertTrue(((int[]) arrays.take(MPI.INT, 0)).length >= 0);
        // two elements for each item
        assertTrue(((double[]) arrays.take(MPI.DOUBLE2, COUNT)).length >= 2 * COUNT);
    }

    @Test
    void twoThatAreInUseAreNotTheSame() throws MPIException
    {
        arrays.give(arrays.take(MPI.INT, COUNT));
        assertNotSame(arrays.take(MPI.INT, COUNT), arrays.take(MPI.INT, COUNT));
    }

    @Test
    void messagesOfAboutTheSameSizeShareTheArray() throws MPIException
    {
        Object first = arrays.take(MPI.INT, COUNT);
        arrays.give(first);
        assertSame(first, arrays.take(MPI.INT, COUNT - 100));
    }

    @Test
    void anArrayThatIsTooShortIsNotUsed() throws MPIException
    {
        arrays.give(arrays.take(MPI.INT, COUNT));
        assertTrue(((int[]) arrays.take(MPI.INT, 8 * COUNT)).length >= 8 * COUNT);
    }

    @Test
    void eachTypeHasItsOwn() throws MPIException
    {
        arrays.give(arrays.take(MPI.INT, COUNT));
        assertEquals(float[].class, arrays.take(MPI.FLOAT, COUNT).getClass());
    }

    @Test
    void theObjectsOfTheUserAreNotKept() throws MPIException
    {
        Object[] objects = (Object[]) arrays.take(MPI.OBJECT, COUNT);
        arrays.give(objects);
        assertEquals(0, arrays.idleBytes());
        assertEquals(COUNT, objects.length);
        assertNotSame(objects, arrays.take(MPI.OBJECT, COUNT));
    }

    @Test
    void theMemoryThatWaitsIsLimitedAndTheOldestGoesFirst() throws MPIException
    {
        // 512 KiB each: there is room for two
        Object a = arrays.take(MPI.BYTE, 1 << 19), b = arrays.take(MPI.BYTE, 1 << 19), c = arrays.take(MPI.BYTE, 1 << 19);

        arrays.give(a);
        arrays.give(b);
        arrays.give(c);
        assertEquals(1 << 20, arrays.idleBytes());
        assertSame(c, arrays.take(MPI.BYTE, 1 << 19));
        assertSame(b, arrays.take(MPI.BYTE, 1 << 19));
        assertNotSame(a, arrays.take(MPI.BYTE, 1 << 19));
        assertEquals(0, arrays.idleBytes());
    }

    @Test
    void anArrayLargerThanTheLimitIsNotKeptAndDoesNotPushTheOthersOut() throws MPIException
    {
        Object small = arrays.take(MPI.BYTE, 1 << 19);
        arrays.give(small);
        arrays.give(arrays.take(MPI.BYTE, 1 << 21));
        assertSame(small, arrays.take(MPI.BYTE, 1 << 19));
    }

    /* A device may let several threads call collectives of different communicators at the same time */
    @Test
    void twoThreadsNeverHaveTheSameArray() throws Exception
    {
        Set<Object> inUse = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
        AtomicInteger shared = new AtomicInteger(), done = new AtomicInteger();
        Thread[] threads = new Thread[4];

        for(int t = 0; t < threads.length; t++)
        {
            threads[t] = new Thread(() ->
            {
                try
                {
                    for(int i = 0; i < 20_000; i++)
                    {
                        Object array = arrays.take(MPI.INT, COUNT);

                        if(!inUse.add(array))
                            shared.incrementAndGet();

                        inUse.remove(array);
                        arrays.give(array);
                    }

                    done.incrementAndGet();
                }
                catch(MPIException e)
                {
                    throw new IllegalStateException(e);
                }
            });
            threads[t].start();
        }

        for(Thread thread : threads)
            thread.join();

        assertEquals(0, shared.get(), "arrays that two threads had at the same time");
        assertEquals(threads.length, done.get(), "threads that finished");
    }
}
