package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.lang.ref.Reference;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * As {@link DeviceBuffersAndGc}, for the arrays that the collector really moves: those of that program are humongous (larger than half a region of
 * the heap), which G1 does not move, so it does not reach a device that keeps the address of an array after the call has returned. These are small
 * enough to be moved, and the messages are of both protocols: eager (a few elements) and rendezvous (larger than the {@code psl} of the run, 64 KB
 * by default), with every kind of non-blocking operation that a device has to keep until it completes, including the ones that a process makes
 * to itself.
 */
@MpiProgram(np = {2})
public class DeviceNonBlockingAndGc
{
    /** An eager message and one that needs the rendezvous protocol (80 000 bytes), both movable by the collector */
    private static final int[] SIZES = {100, 20_000};

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        for(int n : SIZES)
        {
            receiveThenMove(n);
            sendThenMove(n);
            selfSendThenMove(n);
        }

        Devices.done();
    }

    /** The receive is posted and the arrays move before the message arrives: the device must write where the array is now */
    private static void receiveThenMove(int n) throws Exception
    {
        int tag = 100 + n % 1000;

        if(Devices.rank == 1)
        {
            int[] target = new int[n];
            Request receive = Devices.device.irecv(target, 0, n, Devices.pid(0), tag, 1, null);

            DeviceBuffersAndGc.moveArrays();
            Devices.device.send(new int[1], 0, 1, Devices.pid(0), tag + 1, 1);
            receive.iwait();
            Check.equal(pattern(n, 1), target, "a receive of " + n + " ints that was posted before the array moved");
        }
        else
        {
            Devices.device.recv(new int[1], 0, 1, Devices.pid(1), tag + 1, 1);
            Devices.device.send(pattern(n, 1), 0, n, Devices.pid(1), tag, 1);
        }
    }

    /** The sends are posted before the receive and the arrays move: the device must read from where the array is now (or from a copy) */
    private static void sendThenMove(int n) throws Exception
    {
        int tag = 300 + n % 1000;

        if(Devices.rank == 0)
        {
            int[] standard = pattern(n, 2);
            int[] synchronous = pattern(n, 3);
            Request sent = Devices.device.isend(standard, 0, n, Devices.pid(1), tag, 1);
            Request synced = Devices.device.issend(synchronous, 0, n, Devices.pid(1), tag + 1, 1);

            DeviceBuffersAndGc.moveArrays();
            Devices.device.send(new int[1], 0, 1, Devices.pid(1), tag + 2, 1);
            sent.iwait();
            synced.iwait();
            // The program, not the device, keeps the arrays alive until the requests complete
            Reference.reachabilityFence(standard);
            Reference.reachabilityFence(synchronous);
        }
        else
        {
            Devices.device.recv(new int[1], 0, 1, Devices.pid(0), tag + 2, 1);

            int[] first = new int[n];
            int[] second = new int[n];

            Devices.device.recv(first, 0, n, Devices.pid(0), tag, 1);
            Devices.device.recv(second, 0, n, Devices.pid(0), tag + 1, 1);
            Check.equal(pattern(n, 2), first, "an isend of " + n + " ints whose array moved before the receive");
            Check.equal(pattern(n, 3), second, "an issend of " + n + " ints whose array moved before the receive");
        }
    }

    /** A process sends to itself and the arrays move before it receives */
    private static void selfSendThenMove(int n) throws Exception
    {
        int tag = 500 + n % 1000;
        int[] standard = pattern(n, 4 + Devices.rank);
        int[] synchronous = pattern(n, 6 + Devices.rank);
        Request sent = Devices.device.isend(standard, 0, n, Devices.pid(Devices.rank), tag, 1);
        Request synced = Devices.device.issend(synchronous, 0, n, Devices.pid(Devices.rank), tag + 1, 1);

        DeviceBuffersAndGc.moveArrays();

        int[] first = new int[n];
        int[] second = new int[n];

        Devices.device.recv(first, 0, n, Devices.pid(Devices.rank), tag, 1);
        Devices.device.recv(second, 0, n, Devices.pid(Devices.rank), tag + 1, 1);
        sent.iwait();
        synced.iwait();
        Reference.reachabilityFence(standard);
        Reference.reachabilityFence(synchronous);
        Check.equal(pattern(n, 4 + Devices.rank), first, "an isend of " + n + " ints to itself whose array moved before the receive");
        Check.equal(pattern(n, 6 + Devices.rank), second, "an issend of " + n + " ints to itself whose array moved before the receive");
    }

    private static int[] pattern(int n, int k)
    {
        int[] data = new int[n];

        for(int i = 0; i < n; i++)
            data[i] = k * 1_000_003 + i;

        return data;
    }
}
