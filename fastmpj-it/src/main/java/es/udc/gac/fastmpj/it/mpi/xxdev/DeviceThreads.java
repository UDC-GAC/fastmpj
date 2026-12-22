package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;

/**
 * A device that says that it supports {@code THREAD_MULTIPLE} ({@code Device.getThreadLevelSupport}) can be used by several threads of a process at once: each of four
 * threads sends 200 messages with a tag of its own to the same thread of the other process and receives the same number, and what each thread gets is what the thread of the other
 * process sent, in order. A device that supports less is checked with the threads one after another.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceThreads
{
    private static final int THREADS = 4, MESSAGES = 200;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        boolean concurrent = device.getThreadLevelSupport() == Device.THREAD_MULTIPLE;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();

        for(int t = 0; t < THREADS; t++)
        {
            final int tag = t + 1;
            Thread thread = new Thread(() ->
            {
                try
                {
                    exchange(tag);
                }
                catch(Throwable e)
                {
                    failure.compareAndSet(null, e);
                }
            }, "thread-" + t);

            threads.add(thread);

            if(concurrent)
                thread.start();
            else
            {
                thread.start();
                thread.join();
            }
        }

        for(Thread thread : threads)
            thread.join();

        if(failure.get() != null)
            Check.fail("a thread failed: " + failure.get());

        Devices.done();
    }

    /** Sends {@code MESSAGES} messages to the other process and receives as many, with the tag of the thread. */
    private static void exchange(int tag) throws Exception
    {
        Device device = Devices.device;
        int me = Devices.rank, peer = 1 - me;
        List<es.udc.gac.fastmpj.xxdev.Request> sends = new ArrayList<>();

        for(int i = 0; i < MESSAGES; i++)
            sends.add(device.isend(new int[] {me * 100_000 + tag * 1000 + i}, 0, 1, Devices.pid(peer), tag, 20));

        for(int i = 0; i < MESSAGES; i++)
        {
            int[] got = new int[1];

            device.recv(got, 0, 1, Devices.pid(peer), tag, 20);
            Check.equal(peer * 100_000 + tag * 1000 + i, got[0], "the message " + i + " of the thread with the tag " + tag);
        }

        for(es.udc.gac.fastmpj.xxdev.Request send : sends)
            send.iwait();
    }
}
