package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * Every process sends 20 messages of sizes that go from one element to some that need the rendezvous protocol to every process, itself included, with the
 * nonblocking send, and receives the {@code n * 20} that are for it with a receive for any source and any tag: each message arrives once, whole, with the source and tag that it was sent with, and
 * the messages of each source come in the order that they were sent (MPI-1.3 3.5).
 */
@MpiProgram(np = {1, 3, 4, 6}, timeoutSeconds = 120)
public class DeviceAllToAll
{
    private static final int ROUNDS = 20;
    private static final int[] SIZES = {1, 3, 64, 1000, 5000, 40_000, 300_000};

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        int n = Devices.size, me = Devices.rank;
        List<Request> sends = new ArrayList<>();

        for(int round = 0; round < ROUNDS; round++)
            for(int step = 0; step < n; step++)
            {
                int to = (me + step) % n;
                int[] data = new int[SIZES[(round + to) % SIZES.length]];

                data[0] = round;
                data[data.length - 1] = me * 1000 + to;
                sends.add(device.isend(data, 0, data.length, Devices.pid(to), 100 + round % 3, 12));
            }

        int[] next = new int[n];

        for(int i = 0; i < n * ROUNDS; i++)
        {
            int[] data = new int[300_000];
            Status status = device.recv(data, 0, data.length, Device.ANY_PID, Device.ANY_TAG, 12);
            int source = status.getSource().getRank();
            int words = status.getBytes() / 4;

            Check.equal(100 + next[source] % 3, status.getTag(), "the tag of the message " + next[source] + " of the source " + source);
            Check.equal(SIZES[(next[source] + me) % SIZES.length], words, "the size of the message " + next[source] + " of the source " + source);

            if(words > 1)
                Check.equal(next[source], data[0], "the number of the message " + next[source] + " of the source " + source);

            Check.equal(source * 1000 + me, data[words - 1], "the last element of the message " + next[source] + " of the source " + source);
            next[source]++;
        }

        for(Request send : sends)
            send.iwait();

        for(int source = 0; source < n; source++)
            Check.equal(ROUNDS, next[source], "the messages of the source " + source);

        Devices.done();
    }
}
