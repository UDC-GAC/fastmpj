package es.udc.gac.fastmpj.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The commands that work on many nodes do it through this class: the work of the nodes overlaps up to a limit, and what each one
 * came to is reported in the order of the list, whatever order they finish in.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class NodeTasksTest
{
    private static List<Integer> items(int n)
    {
        return IntStream.range(0, n).boxed().collect(Collectors.toList());
    }

    private static void await(CountDownLatch latch)
    {
        try
        {
            assertTrue(latch.await(20, TimeUnit.SECONDS), "a latch was not released: the tasks did not overlap as they should");
        }
        catch(InterruptedException e)
        {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theTasksOverlapUpToTheLimitAndNeverBeyondIt() throws Exception
    {
        // The first four tasks wait for each other: the call can only end if four of them run at the same time
        CyclicBarrier together = new CyclicBarrier(4);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();

        NodeTasks.forEachOrdered(items(20), 4, i ->
        {
            int now = active.incrementAndGet();
            most.accumulateAndGet(now, Math::max);

            try
            {
                if(i < 4)
                    together.await(20, TimeUnit.SECONDS);
                else
                    Thread.sleep(5);
            }
            catch(Exception e)
            {
                throw new IllegalStateException(e);
            }

            active.decrementAndGet();
            return i;
        }, (item, result) -> {});

        assertEquals(4, most.get());
    }

    @Test
    void aLimitOfOneRunsTheTasksOneAfterTheOtherInTheOrderOfTheList()
    {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        List<Integer> started = Collections.synchronizedList(new ArrayList<>());

        NodeTasks.forEachOrdered(items(10), 1, i ->
        {
            most.accumulateAndGet(active.incrementAndGet(), Math::max);
            started.add(i);
            active.decrementAndGet();
            return i;
        }, (item, result) -> {});

        assertEquals(1, most.get());
        assertEquals(items(10), started);
    }

    @Test
    void theResultsAreReportedInTheOrderOfTheListWhateverOrderTheTasksFinishIn()
    {
        // Item 0 cannot end until item 2 has: they finish in the reverse order
        CountDownLatch lastDone = new CountDownLatch(1);
        List<String> reported = new ArrayList<>();

        NodeTasks.forEachOrdered(List.of("a", "b", "c"), 3, name ->
        {
            if(name.equals("a"))
                await(lastDone);
            else if(name.equals("c"))
                lastDone.countDown();

            return name.toUpperCase();
        }, (name, result) -> reported.add(name + "=" + result));

        assertEquals(List.of("a=A", "b=B", "c=C"), reported);
    }

    @Test
    void aResultIsReportedAsSoonAsTheEarlierOnesAreWithoutWaitingForTheLaterTasks()
    {
        // Item 1 cannot end until item 0 has been reported: the report cannot wait for all the tasks
        CountDownLatch firstReported = new CountDownLatch(1);
        List<Integer> reported = new ArrayList<>();

        NodeTasks.forEachOrdered(items(2), 2, i ->
        {
            if(i == 1)
                await(firstReported);

            return i;
        }, (item, result) ->
        {
            reported.add(result);

            if(result == 0)
                firstReported.countDown();
        });

        assertEquals(List.of(0, 1), reported);
    }

    @Test
    void theResultsAreReportedOnTheThreadOfTheCaller()
    {
        Thread caller = Thread.currentThread();
        List<Thread> reporters = new ArrayList<>();

        NodeTasks.forEachOrdered(items(5), 3, i -> i, (item, result) -> reporters.add(Thread.currentThread()));

        assertEquals(5, reporters.size());
        assertTrue(reporters.stream().allMatch(t -> t == caller));
    }

    @Test
    void theThreadsDoNotKeepTheJvmAliveAndTellWhatTheyAreFor()
    {
        AtomicReference<Thread> worker = new AtomicReference<>();

        NodeTasks.forEachOrdered(items(1), 1, i ->
        {
            worker.set(Thread.currentThread());
            return i;
        }, (item, result) -> {});

        assertTrue(worker.get().isDaemon());
        assertTrue(worker.get().getName().startsWith("fmpj-node-"), worker.get().getName());
    }

    @Test
    void anEmptyListDoesNothing()
    {
        AtomicInteger calls = new AtomicInteger();

        NodeTasks.forEachOrdered(List.<Integer>of(), 4, i -> calls.incrementAndGet(), (item, result) -> calls.incrementAndGet());

        assertEquals(0, calls.get());
    }

    @Test
    void aLimitBelowOneIsAProgrammingError()
    {
        assertThrows(IllegalArgumentException.class, () -> NodeTasks.forEachOrdered(items(1), 0, i -> i, (item, result) -> {}));
    }

    @Test
    void aTaskThatFailsEndsTheCallWithItsOwnExceptionAndTheTasksThatHaveNotStartedDoNot()
    {
        AtomicInteger ran = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("node 0 broke");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> NodeTasks.forEachOrdered(items(200), 2, i ->
        {
            if(i == 0)
                throw failure;

            ran.incrementAndGet();

            try
            {
                Thread.sleep(20);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }

            return i;
        }, (item, result) -> {}));

        assertSame(failure, thrown);
        assertTrue(ran.get() < 100, "the rest of the tasks ran: " + ran.get());
    }

    @Test
    void aReporterThatFailsEndsTheCallToo()
    {
        IllegalStateException failure = new IllegalStateException("cannot print");

        assertSame(failure, assertThrows(IllegalStateException.class, () -> NodeTasks.forEachOrdered(items(5), 2, i -> i, (item, result) ->
        {
            throw failure;
        })));
    }

    @Test
    void aCheckedExceptionOfATaskIsWrapped()
    {
        // Function cannot throw checked exceptions, but sneaky ones exist: what comes out must still be a runtime exception of ours
        FMPJRuntimeException thrown = assertThrows(FMPJRuntimeException.class, () -> NodeTasks.forEachOrdered(items(1), 1,
                i -> NodeTasksTest.<RuntimeException>sneaky(new java.io.IOException("disk")), (item, result) -> {}));

        assertInstanceOf(java.io.IOException.class, thrown.getCause());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> Integer sneaky(Throwable t) throws E
    {
        throw (E) t;
    }

    @Test
    void aCallerThatIsInterruptedGivesUpAndInterruptsTheTasks() throws Exception
    {
        CountDownLatch taskStarted = new CountDownLatch(1);
        CountDownLatch taskInterrupted = new CountDownLatch(1);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Boolean> flag = new AtomicReference<>();

        Thread caller = new Thread(() ->
        {
            try
            {
                NodeTasks.forEachOrdered(items(1), 1, i ->
                {
                    taskStarted.countDown();

                    try
                    {
                        Thread.sleep(60_000);
                    }
                    catch(InterruptedException e)
                    {
                        taskInterrupted.countDown();
                    }

                    return i;
                }, (item, result) -> {});
            }
            catch(Throwable t)
            {
                thrown.set(t);
                flag.set(Thread.currentThread().isInterrupted());
            }
        }, "caller");

        caller.start();
        await(taskStarted);
        caller.interrupt();
        caller.join(20_000);

        assertFalse(caller.isAlive());
        assertInstanceOf(FMPJRuntimeException.class, thrown.get());
        assertInstanceOf(InterruptedException.class, thrown.get().getCause());
        assertTrue(flag.get(), "the interruption of the caller is not lost");
        await(taskInterrupted);
    }
}
