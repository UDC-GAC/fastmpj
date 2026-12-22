package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * A receive from any source takes the messages that are for this process, and not the sends that this process has pending to other ones: the process 0 has a large send to the process
 * 1 that is not complete (the process 1 does not receive it until it has sent its own message) and receives from any source with the same tag, and has to get the message of the
 * process 1; the process 1 gets the one of the process 0, whole.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceAnySourceWithPendingSends
{
    private static final int LARGE = 300_000;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        int[] mine = new int[LARGE];

        mine[0] = 100 + Devices.rank;
        mine[LARGE - 1] = 200 + Devices.rank;

        if(Devices.rank == 0)
        {
            Request sent = device.isend(mine, 0, LARGE, Devices.pid(1), 5, 1);
            int[] got = new int[LARGE];
            Status status = device.recv(got, 0, LARGE, Device.ANY_PID, 5, 1);

            Check.equal(1, status.getSource().getRank(), "the source of the message that was received");
            Check.equal(101, got[0], "the first element of the message that was received");
            Check.equal(201, got[LARGE - 1], "the last element of the message that was received");
            sent.iwait();
        }
        else
        {
            Request sent = device.isend(mine, 0, LARGE, Devices.pid(0), 5, 1);

            // The message of the process 0 is not received until the process 0 has been waiting for a while for this one
            Thread.sleep(1000);

            int[] got = new int[LARGE];
            Status status = device.recv(got, 0, LARGE, Devices.pid(0), 5, 1);

            Check.equal(0, status.getSource().getRank(), "the source of the message that the process 1 received");
            Check.equal(100, got[0], "the first element of the message that the process 1 received");
            Check.equal(200, got[LARGE - 1], "the last element of the message that the process 1 received");
            sent.iwait();
        }

        Devices.done();
    }
}
