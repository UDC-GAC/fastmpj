package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * Several messages of the same source, tag and context, large enough for the rendezvous protocol and sent without waiting for each other, are received each in its own receive and in
 * the order that they were sent, with a small message between them: while the receive of one waits for its data, the start of the next ones has already arrived and must not be
 * taken by it. The receives are made one after another, each when the previous one is complete.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousOrder
{
    static final int LARGE = 100_000;
    static final int MESSAGES = 5;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        run(1, false);
        Devices.done();
    }

    /**
     * Two receives are posted and the second is waited for first. The first message is large, the second is small and is sent when the first one is complete (so the end of the
     * rendezvous of the first is already there when the second receive looks for its message, which is not that end), or is large too (so the ends of the two are there, in the order of
     * the messages, and each receive has to take its own).
     */
    static void reversed(int tag, boolean secondLarge) throws Exception
    {
        Device device = Devices.device;
        String what = secondLarge ? "two large messages, the second receive waited for first" : "a large and a small message, the second receive waited for first";
        int[] first = message(0);
        int[] second = secondLarge ? message(2) : message(1);

        if(Devices.rank == 0)
        {
            Request sent = device.isend(first, 0, first.length, Devices.pid(1), tag, 1);

            if(!secondLarge)
                sent.iwait();

            Request sentSecond = device.isend(second, 0, second.length, Devices.pid(1), tag, 1);

            if(secondLarge)
                sent.iwait();

            sentSecond.iwait();
        }
        else
        {
            int[] a = new int[LARGE];
            int[] b = new int[LARGE];
            Request ra = device.irecv(a, 0, LARGE, Devices.pid(0), tag, 1, null);
            Request rb = device.irecv(b, 0, LARGE, Devices.pid(0), tag, 1, null);
            int words = rb.iwait().getBytes() / 4;

            Check.equal(second.length, words, "the size of the second message of " + what);
            Check.equal(second, Arrays.copyOf(b, words), "the contents of the second message of " + what);

            words = ra.iwait().getBytes() / 4;
            Check.equal(first.length, words, "the size of the first message of " + what);
            Check.equal(first, Arrays.copyOf(a, words), "the contents of the first message of " + what);
        }
    }

    /** The message n: large if n is even and small otherwise, and the value of each element says the message and its place. */
    static int[] message(int n)
    {
        int[] data = new int[n % 2 == 0 ? LARGE : 3];

        for(int i = 0; i < data.length; i++)
            data[i] = n * 1_000_003 + i;

        return data;
    }

    static void run(int tag, boolean postedFirst) throws Exception
    {
        Device device = Devices.device;

        if(Devices.rank == 0)
        {
            List<Request> sends = new ArrayList<>();

            for(int n = 0; n < MESSAGES; n++)
            {
                int[] data = message(n);

                sends.add(device.isend(data, 0, data.length, Devices.pid(1), tag, 1));
            }

            for(Request send : sends)
                send.iwait();
        }
        else
        {
            int[][] received = new int[MESSAGES][LARGE];
            Request[] requests = new Request[MESSAGES];

            if(postedFirst)
                for(int n = 0; n < MESSAGES; n++)
                    requests[n] = device.irecv(received[n], 0, LARGE, Devices.pid(0), tag, 1, null);

            for(int n = 0; n < MESSAGES; n++)
            {
                int words;

                if(postedFirst)
                    words = requests[n].iwait().getBytes() / 4;
                else
                    words = device.recv(received[n], 0, LARGE, Devices.pid(0), tag, 1).getBytes() / 4;

                int[] expected = message(n);

                Check.equal(expected.length, words, "the size of the message " + n + (postedFirst ? " (receives posted first)" : ""));
                Check.equal(expected, Arrays.copyOf(received[n], words), "the contents of the message " + n + (postedFirst ? " (receives posted first)" : ""));
            }
        }
    }
}
