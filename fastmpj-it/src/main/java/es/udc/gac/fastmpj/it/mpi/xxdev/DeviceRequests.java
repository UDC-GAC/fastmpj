package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * The requests of the nonblocking operations ({@code es.udc.gac.fastmpj.xxdev.Request}, as the Javadoc of {@code Device.isend} and {@code Device.irecv} say): {@code itest} gives {@code null}
 * while the operation is not complete and the status when it is, {@code iwait} waits for it and gives the status, and many requests can be outstanding at once and complete
 * in any order. A receive that was posted before the message and one for any source are completed by the message that arrives.
 */
@MpiProgram(np = {2})
public class DeviceRequests
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        int me = Devices.rank;

        // A receive that is waiting: not complete until the sender is told that it is there and sends
        if(me == 1)
        {
            int[] got = new int[3];
            Request waiting = device.irecv(got, 0, 3, Devices.pid(0), 1, 1, null);

            Check.that(waiting.itest() == null, "itest of a receive with no message gave a status");

            device.send(new byte[1], 0, 1, Devices.pid(0), 2, 1);

            Status status = waiting.iwait();

            Check.equal(new int[] {4, 5, 6}, got, "what the receive that was waiting received");
            Check.equal(12, status.getBytes(), "the bytes of the receive that was waiting");
            Check.equal(0, status.getSource().getRank(), "the source of the receive that was waiting");

        }
        else
        {
            device.recv(new byte[1], 0, 1, Devices.pid(1), 2, 1);
            device.send(new int[] {4, 5, 6}, 0, 3, Devices.pid(1), 1, 1);
        }

        many();

        Devices.done();
    }

    /** {@code itest} until the request is complete (with a limit: a request that does not complete is a failure and not a hang). */
    private static Status poll(Request request) throws Exception
    {
        long end = System.nanoTime() + 30_000_000_000L;
        Status status;

        while((status = request.itest()) == null)
        {
            Check.that(System.nanoTime() < end, "a request did not complete in 30 s");
            Thread.sleep(1);
        }

        return status;
    }

    /** 300 receives posted for 300 tags and the messages sent in the opposite order; then the same with any source; each is completed by its own message. */
    private static void many() throws Exception
    {
        Device device = Devices.device;
        int count = 300;

        if(Devices.rank == 1)
        {
            int[][] got = new int[count][1];
            Request[] receives = new Request[count];

            for(int tag = 0; tag < count; tag++)
                receives[tag] = device.irecv(got[tag], 0, 1, Devices.pid(0), tag, 8, null);

            device.send(new byte[1], 0, 1, Devices.pid(0), 3, 9);

            for(int tag = 0; tag < count; tag++)
            {
                Status status = receives[tag].iwait();

                Check.equal(tag * 3, got[tag][0], "the message of the receive of the tag " + tag);
                Check.equal(tag, status.getTag(), "the tag in the status of the receive of the tag " + tag);
            }

            // And now with a receive for any source and any tag, polled
            int[] one = new int[1];
            Request any = device.irecv(one, 0, 1, Device.ANY_PID, Device.ANY_TAG, 10, null);

            device.send(new byte[1], 0, 1, Devices.pid(0), 4, 9);

            Status status = poll(any);

            Check.equal(77, one[0], "the message that a receive for any source and tag completed with");
            Check.equal(0, status.getSource().getRank(), "the source of that message");
            Check.equal(42, status.getTag(), "the tag of that message");
        }
        else
        {
            device.recv(new byte[1], 0, 1, Devices.pid(1), 3, 9);

            Request[] sends = new Request[count];

            for(int tag = count - 1; tag >= 0; tag--)
                sends[tag] = device.isend(new int[] {tag * 3}, 0, 1, Devices.pid(1), tag, 8);

            for(Request send : sends)
                send.iwait();

            device.recv(new byte[1], 0, 1, Devices.pid(1), 4, 9);
            device.send(new int[] {77}, 0, 1, Devices.pid(1), 42, 10);
        }
    }
}
