package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * The arrays of the non-blocking operations are the program's until the request completes (the Javadoc of {@code Device.isend} and
 * {@code Device.irecv}), and the JVM may move them in memory meanwhile: a send must not read, and a receive must not write, the place where an
 * array was. The program lets the garbage collector move the arrays of the operations that are in flight, in both directions, and checks the
 * data. The messages are large enough to travel with the rendezvous protocol, so the data is read or written after the call has returned.
 */
@MpiProgram(np = {2})
public class DeviceBuffersAndGc
{
    private static final int SIZE = 400_000;
    private static final int MESSAGES = 4;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        int[] ready = new int[1];

        // Sends in flight while the arrays move: the receiver starts late
        if(Devices.rank == 0)
        {
            int[][] data = new int[MESSAGES][];
            Request[] sends = new Request[MESSAGES];

            for(int k = 0; k < MESSAGES; k++)
            {
                data[k] = pattern(k);
                sends[k] = k % 2 == 0 ? device.isend(data[k], 0, SIZE, Devices.pid(1), 10 + k, 1) : device.issend(data[k], 0, SIZE, Devices.pid(1), 10 + k, 1);
            }

            moveArrays();

            for(Request send : sends)
                send.iwait();
        }
        else
        {
            Thread.sleep(1000);

            for(int k = 0; k < MESSAGES; k++)
            {
                int[] got = new int[SIZE];

                device.recv(got, 0, SIZE, Devices.pid(0), 10 + k, 1);
                Check.equal(pattern(k), got, "the message " + k + " that was sent while the array moved");
            }
        }

        // Receives in flight while the arrays move: the sender starts when the receiver says so
        if(Devices.rank == 1)
        {
            int[][] targets = new int[MESSAGES][];
            Request[] receives = new Request[MESSAGES];

            for(int k = 0; k < MESSAGES; k++)
            {
                targets[k] = new int[SIZE];
                receives[k] = device.irecv(targets[k], 0, SIZE, Devices.pid(0), 20 + k, 1, null);
            }

            moveArrays();
            device.send(ready, 0, 1, Devices.pid(0), 30, 1);

            for(int k = 0; k < MESSAGES; k++)
            {
                receives[k].iwait();
                Check.equal(pattern(k + 100), targets[k], "the message " + k + " that was received while the array moved");
            }
        }
        else
        {
            device.recv(ready, 0, 1, Devices.pid(1), 30, 1);

            for(int k = 0; k < MESSAGES; k++)
                device.send(pattern(k + 100), 0, SIZE, Devices.pid(1), 20 + k, 1);
        }

        Devices.done();
    }

    private static int[] pattern(int k)
    {
        int[] data = new int[SIZE];

        for(int i = 0; i < SIZE; i++)
            data[i] = k * 1_000_003 + i;

        return data;
    }

    /** Garbage and full collections, which compact the heap: the arrays that are alive are moved. */
    static void moveArrays()
    {
        for(int round = 0; round < 10; round++)
        {
            int[][] garbage = new int[40][];

            for(int i = 0; i < garbage.length; i++)
                garbage[i] = new int[100_000];

            System.gc();
        }
    }
}
