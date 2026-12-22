package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import mpi.Datatype;
import mpi.MPI;

/**
 * The buffers that a device sends and receives (Javadoc of {@code es.udc.gac.fastmpj.xxdev.Device}): arrays of every primitive type and of objects, with an offset and a count in
 * elements, by each of the four send operations ({@code send}, {@code isend}, {@code ssend} and {@code issend}). What was sent is what arrives, where the offset of the
 * receive says, and the rest of the array is as it was. The status has the rank and the tag of the sender and the number of bytes of the message (the elements
 * times their size; for objects it is the number of objects that is counted), also when the receive has room for more.
 */
@MpiProgram(np = {2})
public class DeviceTypes
{
    private static final int[] SIZE = {1, 2, 2, 1, 4, 8, 4, 8};

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Datatype[] types = Values.TYPES;

        for(int t = 0; t < types.length; t++)
            for(int mode = 0; mode < 4; mode++)
                for(int capacity : new int[] {5, 9})
                    exchange(types[t], t, mode, capacity);

        // Messages of no elements
        for(int mode = 0; mode < 4; mode++)
            empty(mode);

        Devices.done();
    }

    private static void exchange(Datatype type, int index, int mode, int capacity) throws Exception
    {
        Device device = Devices.device;
        int tag = 10 + index * 4 + mode, context = 3;
        String what = Values.name(type) + " by " + new String[] {"send", "isend", "ssend", "issend"}[mode] + " with room for " + capacity;

        if(Devices.rank == 0)
        {
            Object data = Values.make(type, 12, 3 + index);

            switch(mode)
            {
                case 0:
                    device.send(data, 3, 5, Devices.pid(1), tag, context);
                    break;
                case 1:
                    device.isend(data, 3, 5, Devices.pid(1), tag, context).iwait();
                    break;
                case 2:
                    device.ssend(data, 3, 5, Devices.pid(1), tag, context);
                    break;
                default:
                    device.issend(data, 3, 5, Devices.pid(1), tag, context).iwait();
                    break;
            }
        }
        else
        {
            Object data = Values.make(type, 12, 3 + index);
            Object got = Values.blank(type, 2 + capacity + 3);
            Status status = device.recv(got, 2, capacity, Devices.pid(0), tag, context);

            Values.equal(type, data, 3, got, 2, 5, what + ": the elements");
            Values.equal(type, Values.blank(type, 2), 0, got, 0, 2, what + ": before the offset");
            Values.equal(type, Values.blank(type, capacity - 5 + 3), 0, got, 2 + 5, capacity - 5 + 3, what + ": after the elements");

            Check.equal(0, status.getSource().getRank(), what + ": the source");
            Check.equal(tag, status.getTag(), what + ": the tag");

            if(type == MPI.OBJECT)
            {
                Check.equal(5, status.getNumObj(), what + ": the objects");
                Check.that(status.getBytes() > 0, what + ": the bytes of the serialised objects");
            }
            else
                Check.equal(5 * SIZE[index], status.getBytes(), what + ": the bytes");
        }
    }

    private static void empty(int mode) throws Exception
    {
        Device device = Devices.device;
        int tag = 200 + mode;
        String what = "an empty message by " + new String[] {"send", "isend", "ssend", "issend"}[mode];

        if(Devices.rank == 0)
        {
            int[] data = new int[4];

            switch(mode)
            {
                case 0:
                    device.send(data, 2, 0, Devices.pid(1), tag, 1);
                    break;
                case 1:
                    device.isend(data, 2, 0, Devices.pid(1), tag, 1).iwait();
                    break;
                case 2:
                    device.ssend(data, 2, 0, Devices.pid(1), tag, 1);
                    break;
                default:
                    device.issend(data, 2, 0, Devices.pid(1), tag, 1).iwait();
                    break;
            }
        }
        else
        {
            int[] got = {7, 7, 7, 7};
            Status status = device.recv(got, 1, 3, Devices.pid(0), tag, 1);

            Check.equal(new int[] {7, 7, 7, 7}, got, what + ": the array");
            Check.equal(0, status.getBytes(), what + ": the bytes");
            Check.equal(0, status.getSource().getRank(), what + ": the source");
            Check.equal(tag, status.getTag(), what + ": the tag");

            // A receive that is posted before the message: rank 0 sends it when it is told that the receive is there
            Request request = device.irecv(got, 0, 4, Devices.pid(0), tag + 100, 1, null);

            device.send(new byte[1], 0, 1, Devices.pid(0), tag + 200, 1);
            Check.equal(0, request.iwait().getBytes(), what + ": the bytes of an empty message that a receive was waiting for");
        }

        if(Devices.rank == 0)
        {
            device.recv(new byte[1], 0, 1, Devices.pid(1), tag + 200, 1);
            device.send(new int[1], 0, 0, Devices.pid(1), tag + 100, 1);
        }
    }
}
