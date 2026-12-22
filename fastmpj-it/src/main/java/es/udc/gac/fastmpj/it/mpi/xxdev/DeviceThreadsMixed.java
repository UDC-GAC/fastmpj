package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * As {@link DeviceThreads}, with what makes the threads of a process depend on each other inside a device: six threads per process, each exchanging messages with
 * the next and the previous process of a ring (with two processes both are the other one) with a tag of its own, at the same time as the rest. The messages are
 * of sizes that go from one element to some that need the rendezvous protocol, are sent with {@code isend} and {@code issend}, and are received with all the ways
 * that a thread has to wait: {@code recv}, {@code irecv} with {@code iwait}, {@code irecv} with a loop of {@code itest}, {@code probe} followed by {@code recv},
 * {@code iprobe} in a loop followed by {@code irecv}, and a receive for any source. Some threads delay their receive so that the message is there before it is
 * posted, and the threads do a different number of rounds, so some leave while the rest still wait for large messages. Every message must arrive whole, in the
 * order of its thread, with the source, tag and size that it was sent with.
 * <p>
 * It is the pattern in which several threads wait at once and each message is for a thread other than the one that happens to read the network, so a device that
 * lets the waiting threads read the network (niodev) hands the reading over between them all the time. A device that does not support {@code THREAD_MULTIPLE}
 * is checked with the threads one after another.
 */
@MpiProgram(np = {2, 3}, timeoutSeconds = 180)
public class DeviceThreadsMixed
{
    private static final int CONTEXT = 8;

    /** The number of rounds of each thread: the thread 0 is done long before the others. */
    private static final int[] ROUNDS = {5, 40, 40, 20, 30, 12};

    /** In elements of {@code int}: 4 bytes to 1 MB. The rendezvous protocol starts at 64 KB by default, which is 16384 elements. */
    private static final int[] SIZES = {1, 17, 1000, 20_000, 250_000};

    private static final int WAYS_TO_RECEIVE = 6;

    /** A thread that tests or probes for longer than this fails, instead of waiting for the timeout of the whole job. */
    private static final long LIMIT_NANOS = 90_000_000_000L;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        boolean concurrent = Devices.device.getThreadLevelSupport() == Device.THREAD_MULTIPLE;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();

        for(int t = 0; t < ROUNDS.length; t++)
        {
            final int thread = t;
            Thread worker = new Thread(() ->
            {
                try
                {
                    exchange(thread);
                }
                catch(Throwable e)
                {
                    failure.compareAndSet(null, e);
                }
            }, "thread-" + t);

            threads.add(worker);
            worker.start();

            if(!concurrent)
                worker.join();
        }

        for(Thread worker : threads)
            worker.join();

        if(failure.get() != null)
            Check.fail("a thread failed: " + failure.get());

        Devices.done();
    }

    private static int size(int thread, int round)
    {
        return SIZES[(round * 3 + thread * 2) % SIZES.length];
    }

    private static int[] message(int sender, int thread, int round, int size)
    {
        int[] data = new int[size];

        for(int k = 0; k < size; k++)
            data[k] = sender * 1_000_003 + thread * 10_007 + round * 101 + k;

        return data;
    }

    private static void exchange(int thread) throws Exception
    {
        final Device device = Devices.device;
        final int me = Devices.rank, next = (me + 1) % Devices.size, previous = (me + Devices.size - 1) % Devices.size;
        final int tag = thread + 1;

        for(int round = 0; round < ROUNDS[thread]; round++)
        {
            int size = size(thread, round);
            String what = "the message " + round + " of the thread " + thread + " (" + size + " elements)";
            Request send = round % 2 == 0 ? device.isend(message(me, thread, round, size), 0, size, Devices.pid(next), tag, CONTEXT)
                    : device.issend(message(me, thread, round, size), 0, size, Devices.pid(next), tag, CONTEXT);

            if(thread % 2 == 1 && round % 7 == 3)
                Thread.sleep(2); /* the message of the previous process is there before the receive is posted */

            int[] received = new int[size];
            Status status;

            switch((round + thread) % WAYS_TO_RECEIVE)
            {
                case 0:
                    status = device.recv(received, 0, size, Devices.pid(previous), tag, CONTEXT);
                    break;

                case 1:
                    status = device.irecv(received, 0, size, Devices.pid(previous), tag, CONTEXT, new Status()).iwait();
                    break;

                case 2:
                    status = spin(device.irecv(received, 0, size, Devices.pid(previous), tag, CONTEXT, new Status()));
                    break;

                case 3:
                    Status probed = device.probe(Devices.pid(previous), tag, CONTEXT);

                    Check.equal(previous, probed.getSource().getRank(), "the source of the probe of " + what);
                    Check.equal(4L * size, probed.getBytes(), "the size in the probe of " + what);
                    status = device.recv(received, 0, size, Devices.pid(previous), tag, CONTEXT);
                    break;

                case 4:
                    long deadline = System.nanoTime() + LIMIT_NANOS;

                    while(device.iprobe(Devices.pid(previous), tag, CONTEXT) == null)
                    {
                        Check.that(System.nanoTime() < deadline, "the iprobe of " + what + " found no message");
                        Thread.onSpinWait();
                    }

                    status = device.irecv(received, 0, size, Devices.pid(previous), tag, CONTEXT, new Status()).iwait();
                    break;

                default:
                    status = device.irecv(received, 0, size, Device.ANY_PID, tag, CONTEXT, new Status()).iwait();
                    break;
            }

            Check.equal(previous, status.getSource().getRank(), "the source of " + what);
            Check.equal(tag, status.getTag(), "the tag of " + what);
            Check.equal(4L * size, status.getBytes(), "the size of " + what);
            Check.equal(message(previous, thread, round, size), received, "the content of " + what);

            if(round % 3 == 0)
                send.iwait();
            else
                spin(send);
        }
    }

    /** Waits for the request by testing it, as a program that does other things in between would. */
    private static Status spin(Request request)
    {
        long deadline = System.nanoTime() + LIMIT_NANOS;
        Status status;

        while((status = request.itest()) == null)
        {
            Check.that(System.nanoTime() < deadline, "a request that is tested did not complete");
            Thread.onSpinWait();
        }

        return status;
    }
}
