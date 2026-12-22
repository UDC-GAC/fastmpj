package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * Two receives for any tag are posted, with room for a large message, and a third one for the tag 99. The process 0 sends a small message with the tag 7, a large one with the tag 8
 * and a small one with the tag 99, and the process 1 waits first for the third receive, which does not take the first two messages: the first receive gets the small message and the
 * second the large one, as the messages of a source are received in the order that they were sent whatever their tags (MPI-1.3 3.5), and the order of the waits does not matter.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousAnyTag
{
    private static final int LARGE = 100_000;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 0)
        {
            int[] large = new int[LARGE];

            large[0] = 77;
            large[LARGE - 1] = 78;

            // The process 1 says that its receives are posted, so that the messages arrive while it is looking at another one
            device.recv(new byte[1], 0, 1, Devices.pid(1), 1, 2);

            Request small = device.isend(new int[] {1, 2, 3}, 0, 3, Devices.pid(1), 7, 1);
            Request big = device.isend(large, 0, LARGE, Devices.pid(1), 8, 1);
            Request last = device.isend(new int[] {99}, 0, 1, Devices.pid(1), 99, 1);

            small.iwait();
            big.iwait();
            last.iwait();
        }
        else
        {
            int[] a = new int[LARGE];
            int[] b = new int[LARGE];
            int[] c = new int[1];
            Request ra = device.irecv(a, 0, LARGE, Devices.pid(0), Device.ANY_TAG, 1, null);
            Request rb = device.irecv(b, 0, LARGE, Devices.pid(0), Device.ANY_TAG, 1, null);
            Request rc = device.irecv(c, 0, 1, Devices.pid(0), 99, 1, null);

            device.send(new byte[1], 0, 1, Devices.pid(0), 1, 2);
            rc.iwait();

            Check.equal(99, c[0], "the message of the tag 99");

            Status first = ra.iwait();

            Check.equal(7, first.getTag(), "the tag of the first message");
            Check.equal(12, first.getBytes(), "the size of the first message");
            Check.equal(new int[] {1, 2, 3}, Arrays.copyOf(a, 3), "the contents of the first message");

            Status second = rb.iwait();

            Check.equal(8, second.getTag(), "the tag of the second message");
            Check.equal(4 * LARGE, second.getBytes(), "the size of the second message");
            Check.equal(77, b[0], "the first element of the second message");
            Check.equal(78, b[LARGE - 1], "the last element of the second message");
        }

        Devices.done();
    }
}
