package es.udc.gac.fastmpj.xxdev.niodev;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NIORendezvousSendersTest
{
    @Test
    void theThreadsAreDaemonsWithAName()
    {
        Thread thread = NIORendezvousSenders.newThread(() -> {});

        assertTrue(thread.isDaemon());
        assertTrue(thread.getName().startsWith("niodev-rendezvous-"), thread.getName());
    }

    /** Sends that wait for each other must all run at once: a bounded pool would leave some of them in a queue and the job would hang. */
    @Test
    void asManySendsAsNeededRunAtTheSameTime() throws InterruptedException
    {
        final int sends = 32;
        NIORendezvousSenders senders = new NIORendezvousSenders();
        CountDownLatch allRunning = new CountDownLatch(sends);
        CountDownLatch done = new CountDownLatch(sends);

        for(int i = 0; i < sends; i++)
        {
            senders.execute(() ->
            {
                allRunning.countDown();
                try
                {
                    allRunning.await();
                }
                catch(InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
                done.countDown();
            });
        }

        assertTrue(done.await(10, TimeUnit.SECONDS), "all the sends ran at the same time, " + done.getCount() + " are still waiting");
        senders.shutdown();
    }

    @Test
    void aThreadThatHasFinishedIsReused() throws InterruptedException
    {
        NIORendezvousSenders senders = new NIORendezvousSenders();
        AtomicReference<Thread> first = new AtomicReference<>();
        AtomicReference<Thread> second = new AtomicReference<>();
        CountDownLatch firstDone = new CountDownLatch(1);
        CountDownLatch secondDone = new CountDownLatch(1);

        senders.execute(() ->
        {
            first.set(Thread.currentThread());
            firstDone.countDown();
        });
        assertTrue(firstDone.await(10, TimeUnit.SECONDS));
        Thread.sleep(100);

        senders.execute(() ->
        {
            second.set(Thread.currentThread());
            secondDone.countDown();
        });
        assertTrue(secondDone.await(10, TimeUnit.SECONDS));

        assertEquals(first.get(), second.get(), "the second send did not create a thread");
        senders.shutdown();
    }
}
