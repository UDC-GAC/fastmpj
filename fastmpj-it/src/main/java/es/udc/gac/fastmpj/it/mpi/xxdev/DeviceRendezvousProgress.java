package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * The process 1 posts a receive for a large message and then waits for a small message of another context; the process 0 sends the large one, waits for it to be complete and only
 * then sends the small one. So the rendezvous has to progress while the process 1 is waiting for something else: the receive that is posted is answered without anyone waiting for it.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousProgress
{
    private static final int LARGE = 100_000;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 0)
        {
            int[] large = new int[LARGE];

            large[0] = 5;
            large[LARGE - 1] = 6;

            // The receive is posted when the process 1 says so, so the start of the rendezvous cannot arrive before it
            device.recv(new byte[1], 0, 1, Devices.pid(1), 1, 3);
            device.isend(large, 0, LARGE, Devices.pid(1), 1, 1).iwait();
            device.send(new int[] {9}, 0, 1, Devices.pid(1), 2, 2);
        }
        else
        {
            int[] big = new int[LARGE];
            Request posted = device.irecv(big, 0, LARGE, Devices.pid(0), 1, 1, null);
            int[] small = new int[1];

            device.send(new byte[1], 0, 1, Devices.pid(0), 1, 3);
            device.recv(small, 0, 1, Devices.pid(0), 2, 2);
            Check.equal(9, small[0], "the small message");

            posted.iwait();
            Check.equal(5, big[0], "the first element of the large message");
            Check.equal(6, big[LARGE - 1], "the last element of the large message");
        }

        Devices.done();
    }
}
