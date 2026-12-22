package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * How a receive picks its message (MPI-1.3 3.2.4 and 3.5, which the device implements with the process id, the tag and the context): only a message with the
 * same context, and with the source and the tag that it asks for, or the wild-cards {@code ANY_PID} and {@code ANY_TAG}; the status says the source and the tag that the
 * message had; messages of the same source, tag and context are taken in the order that they were sent (they are mixed with the messages of another process, and sent
 * and received in sizes that go from a few bytes to some that need the rendezvous protocol). The processes 0 and 1 send, the process 2 receives.
 */
@MpiProgram(np = {3})
public class DeviceMatching
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        selective();
        ordering();

        Devices.done();
    }

    /**
     * The same tag in two contexts and two sources: each receive gets the one that it asks for, in the order that it asks, not the order of arrival. Then four
     * messages of each source in a third context, taken with the wild-cards.
     */
    private static void selective() throws Exception
    {
        Device device = Devices.device;

        if(Devices.rank < 2)
        {
            List<Request> sends = new ArrayList<>();

            // The value says who sent it, in which context and with which tag
            for(int context = 1; context <= 2; context++)
                for(int tag = 5; tag <= 6; tag++)
                    sends.add(device.isend(new int[] {Devices.rank * 1000 + context * 100 + tag}, 0, 1, Devices.pid(2), tag, context));

            // Context 3: tags 5, 6, 5, 6, and the number of the message of its tag
            for(int k = 0; k < 4; k++)
                sends.add(device.isend(new int[] {Devices.rank * 1000 + 300 + (5 + k % 2) * 10 + k / 2}, 0, 1, Devices.pid(2), 5 + k % 2, 3));

            for(Request send : sends)
                send.iwait();

            return;
        }

        int[] got = new int[1];

        // Exact: the last that was sent first
        for(int source = 1; source >= 0; source--)
            for(int context = 2; context >= 1; context--)
                for(int tag = 6; tag >= 5; tag--)
                {
                    Status status = device.recv(got, 0, 1, Devices.pid(source), tag, context);

                    Check.equal(source * 1000 + context * 100 + tag, got[0], "the message of the source " + source + ", context " + context + " and tag " + tag);
                    Check.equal(source, status.getSource().getRank(), "the source in the status");
                    Check.equal(tag, status.getTag(), "the tag in the status");
                }

        // With wild-cards: the status says who it was, and the messages of a source and a tag come in the order that they were sent
        int[][] taken = new int[2][2];

        for(int round = 0; round < 8; round++)
        {
            Status status;

            if(round == 0)
                status = device.recv(got, 0, 1, Device.ANY_PID, 5, 3);
            else if(round == 1)
                status = device.recv(got, 0, 1, Device.ANY_PID, 6, 3);
            else if(round == 2)
                status = device.recv(got, 0, 1, Devices.pid(1), Device.ANY_TAG, 3);
            else
                status = device.recv(got, 0, 1, Device.ANY_PID, Device.ANY_TAG, 3);

            int source = status.getSource().getRank(), tag = status.getTag();

            Check.that(source == 0 || source == 1, "the source of round " + round + " is " + source);
            Check.that(tag == 5 || tag == 6, "the tag of round " + round + " is " + tag);

            if(round == 2)
                Check.equal(1, source, "the source of a receive that asks for the process 1");

            Check.equal(source * 1000 + 300 + tag * 10 + taken[source][tag - 5], got[0], "round " + round + ", the message " + taken[source][tag - 5] + " of the source " + source + " and the tag " + tag);
            taken[source][tag - 5]++;
        }
    }

    /** Messages of the same source, tag and context arrive in order; the other messages are between them. */
    private static void ordering() throws Exception
    {
        Device device = Devices.device;
        int[] sizes = {1, 7, 100, 4096, 70_000, 600_000};
        int count = 60;

        if(Devices.rank < 2)
        {
            List<Request> sends = new ArrayList<>();

            for(int i = 0; i < count; i++)
            {
                int[] data = new int[sizes[i % sizes.length]];

                data[0] = i;
                data[data.length - 1] = i + 1000 * Devices.rank;
                sends.add(device.isend(data, 0, data.length, Devices.pid(2), 9, 4));
                sends.add(device.isend(new int[] {-i}, 0, 1, Devices.pid(2), 10, 4));
            }

            for(Request send : sends)
                send.iwait();

            return;
        }

        // All the messages of the process 1 with any source in between: the order of each source is kept
        int[] next = new int[2];

        for(int i = 0; i < 2 * count; i++)
        {
            int[] data = new int[600_000];
            Status status = device.recv(data, 0, data.length, Device.ANY_PID, 9, 4);
            int source = status.getSource().getRank();
            int words = status.getBytes() / 4;

            // A message of one element has only the last one
            if(words > 1)
                Check.equal(next[source], data[0], "the order of the messages of the source " + source + ": the message");

            Check.equal(sizes[next[source] % sizes.length], words, "the size of the message " + next[source] + " of the source " + source);
            Check.equal(next[source] + 1000 * source, data[words - 1], "the last element of the message " + next[source] + " of the source " + source);
            next[source]++;
        }

        // The small ones are in order as well, whichever they are taken with
        int[] small = new int[2];

        for(int i = 0; i < 2 * count; i++)
        {
            int[] data = new int[1];
            Status status = device.recv(data, 0, 1, Device.ANY_PID, 10, 4);
            int source = status.getSource().getRank();

            Check.equal(-small[source], data[0], "the order of the small messages of the source " + source);
            small[source]++;
        }
    }
}
