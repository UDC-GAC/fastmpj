package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * A message of a context is only seen by the receives and probes of the same context, also with the wild-cards (the contexts are what keeps
 * apart the messages of the communicators): a receive or a probe for any source and tag does not take the message that arrived first if it
 * is of another context, and a receive for any tag that is waiting does not take the messages of the other contexts.
 */
@MpiProgram(np = {2})
public class DeviceContextIsolation
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 1)
        {
            // The message of the context 6 arrives first
            device.send(new int[] {6}, 0, 1, Devices.pid(0), 5, 6);
            device.send(new int[] {7}, 0, 1, Devices.pid(0), 6, 7);

            // A receive of the context 8 for any tag is waiting at the other process: the messages of the context 9 are not for it
            device.recv(new int[1], 0, 1, Devices.pid(0), 1, 10);
            device.send(new int[] {9}, 0, 1, Devices.pid(0), 7, 9);
            device.recv(new int[1], 0, 1, Devices.pid(0), 1, 10);
            device.send(new int[] {8}, 0, 1, Devices.pid(0), 7, 8);
        }
        else
        {
            // Both messages are there
            while(device.iprobe(Devices.pid(1), 6, 7) == null)
                Thread.sleep(10);

            Status seen = device.iprobe(Device.ANY_PID, Device.ANY_TAG, 7);

            Check.that(seen != null, "a probe for any source and tag does not see the message of the context 7");
            Check.equal(6, seen.getTag(), "the tag that a probe for any tag finds in the context 7");

            int[] got = new int[1];
            Status status = device.recv(got, 0, 1, Device.ANY_PID, Device.ANY_TAG, 7);

            Check.equal(6, status.getTag(), "the tag of the message that a receive for any tag takes in the context 7");
            Check.equal(7, got[0], "the data of the message that a receive for any tag takes in the context 7");

            status = device.recv(got, 0, 1, Device.ANY_PID, Device.ANY_TAG, 6);

            Check.equal(5, status.getTag(), "the tag of the message that is in the context 6");
            Check.equal(6, got[0], "the data of the message that is in the context 6");

            Request waiting = device.irecv(got, 0, 1, Device.ANY_PID, Device.ANY_TAG, 8, null);
            int[] other = new int[1];

            device.send(new int[1], 0, 1, Devices.pid(1), 1, 10);
            status = device.recv(other, 0, 1, Devices.pid(1), 7, 9);

            Check.equal(9, other[0], "the message of the context 9");
            Check.that(waiting.itest() == null, "a message of the context 9 completed a receive of the context 8");

            device.send(new int[1], 0, 1, Devices.pid(1), 1, 10);
            status = waiting.iwait();

            Check.equal(7, status.getTag(), "the tag of the message that completes the receive of the context 8");
            Check.equal(8, got[0], "the data of the message that completes the receive of the context 8");
        }

        Devices.done();
    }
}
