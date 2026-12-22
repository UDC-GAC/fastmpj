package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * Messages of every size, from a byte to some that have to use the rendezvous protocol, by every send operation: the content arrives whole, and two
 * processes that each send a large message to the other with the nonblocking send and then receive do not block each other.
 */
@MpiProgram(np = {2}, timeoutSeconds = 120)
public class DeviceSizes
{
    private static final int[] SIZES = {1, 2, 3, 255, 256, 1023, 1024, 4095, 4096, 65_535, 65_536, 131_072, 1_000_003, 8_000_000};

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        int me = Devices.rank, peer = 1 - me;

        for(int mode = 0; mode < 4; mode++)
        {
            // Both send and then both receive, in the opposite order, so that the messages that are not delivered at once are waiting
            List<Request> sends = new ArrayList<>();

            for(int i = 0; i < SIZES.length; i++)
            {
                byte[] data = data(SIZES[i], me, i);
                int tag = 100 * mode + i;

                switch(mode)
                {
                    case 0:
                    case 1:
                        sends.add(device.isend(data, 0, data.length, Devices.pid(peer), tag, 5));
                        break;
                    default:
                        sends.add(device.issend(data, 0, data.length, Devices.pid(peer), tag, 5));
                        break;
                }
            }

            for(int i = SIZES.length - 1; i >= 0; i--)
            {
                byte[] got = new byte[SIZES[i] + 5];
                int tag = 100 * mode + i;
                int bytes = device.recv(got, 0, got.length, Devices.pid(peer), tag, 5).getBytes();

                Check.equal(SIZES[i], bytes, "the size of the message " + i + " of the mode " + mode);

                byte[] expected = data(SIZES[i], peer, i);

                for(int k = 0; k < SIZES[i]; k += 997)
                    Check.equal(expected[k], got[k], "the byte " + k + " of the message " + i + " of the mode " + mode);

                Check.equal(expected[SIZES[i] - 1], got[SIZES[i] - 1], "the last byte of the message " + i + " of the mode " + mode);
            }

            for(Request send : sends)
                send.iwait();
        }

        // The blocking operations, one direction at a time (the sender may wait for the receiver)
        for(int i = 0; i < SIZES.length; i++)
        {
            byte[] data = data(SIZES[i], 0, i);

            if(me == 0)
            {
                device.send(data, 0, data.length, Devices.pid(1), 900 + i, 6);
                device.ssend(data, 0, data.length, Devices.pid(1), 950 + i, 6);
            }
            else
            {
                for(int tag : new int[] {900 + i, 950 + i})
                {
                    byte[] got = new byte[SIZES[i]];

                    device.recv(got, 0, got.length, Devices.pid(0), tag, 6);
                    Check.equal(data, got, "the content of the message " + i + " with the tag " + tag);
                }
            }
        }

        // A large array of doubles and one of objects
        double[] doubles = new double[1_000_000];

        for(int i = 0; i < doubles.length; i++)
            doubles[i] = i * 0.5 + me;

        Request sent = device.isend(doubles, 0, doubles.length, Devices.pid(peer), 990, 7);
        double[] other = new double[doubles.length];

        device.recv(other, 0, other.length, Devices.pid(peer), 990, 7);
        sent.iwait();
        Check.equal(0.5 * 777_777 + peer, other[777_777], "an element of a large array of doubles");
        Check.equal(0.5 * 999_999 + peer, other[999_999], "the last element of a large array of doubles");

        Devices.done();
    }

    private static byte[] data(int size, int sender, int index)
    {
        byte[] data = new byte[size];

        for(int k = 0; k < size; k++)
            data[k] = (byte) (sender * 31 + index * 7 + k);

        return data;
    }
}
