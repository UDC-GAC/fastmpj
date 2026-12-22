package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import mpi.Datatype;
import mpi.MPI;

/**
 * The content of a small message that a non-blocking receive gets, with the message already there when the receive is posted and with the message
 * arriving afterwards, for every type of array, with an offset, with room for more than the message, and by a specific source and tag or by any. A
 * device may complete the receive of a message that has already arrived inside {@code irecv} itself, and it may copy the data of one that arrives later
 * in the call that completes the receive; in both the data must end up in the array where the offset says, nothing else of the array may change and the
 * status must say who sent it, with which tag and how many bytes.
 */
@MpiProgram(np = {2})
public class DeviceEagerReceive
{
    private static final int[] SIZE = {1, 2, 2, 1, 4, 8, 4, 8};
    private static final int CONTEXT = 4;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Datatype[] types = Values.TYPES;
        int tag = 10;

        for(int t = 0; t < types.length; t++)
            for(int capacity : new int[] {5, 9})
                for(int match = 0; match < 3; match++)
                    for(boolean arrived : new boolean[] {true, false})
                        for(boolean poll : new boolean[] {true, false})
                            exchange(types[t], t, capacity, match, arrived, poll, tag++);

        Devices.done();
    }

    /**
     * @param match 0: source and tag are given, 1: any source, 2: any tag
     * @param arrived the message is waiting when the receive is posted
     * @param poll the receive is completed with {@code itest} until it is done, not with {@code iwait}
     */
    private static void exchange(Datatype type, int index, int capacity, int match, boolean arrived, boolean poll, int tag) throws Exception
    {
        Device device = Devices.device;
        String what = Values.name(type) + " with room for " + capacity + (arrived ? ", the message already there" : ", the message arriving afterwards")
            + (match == 1 ? ", from any source" : match == 2 ? ", with any tag" : "") + (poll ? ", with itest" : ", with iwait");
        // The token is the last message of the sender in the case of a message that is waiting, and the go-ahead of the receiver otherwise
        int token = 5000 + tag;

        if(Devices.rank == 0)
        {
            Object data = Values.make(type, 12, 3 + index);

            if(!arrived)
                device.recv(new int[1], 0, 1, Devices.pid(1), token, CONTEXT);

            device.send(data, 3, 5, Devices.pid(1), tag, CONTEXT);

            if(arrived)
                device.send(new int[1], 0, 1, Devices.pid(1), token, CONTEXT);
        }
        else
        {
            Object data = Values.make(type, 12, 3 + index);
            Object got = Values.blank(type, 2 + capacity + 3);
            Request receive;

            if(arrived)
            {
                // Messages of one process arrive in order: with the token received, the message is in the device
                device.recv(new int[1], 0, 1, Devices.pid(0), token, CONTEXT);
                receive = irecv(got, 2, capacity, match, tag);
            }
            else
            {
                receive = irecv(got, 2, capacity, match, tag);
                device.send(new int[1], 0, 1, Devices.pid(0), token, CONTEXT);
            }

            Status status = poll ? poll(receive, what) : receive.iwait();

            Values.equal(type, data, 3, got, 2, 5, what + ": the elements");
            Values.equal(type, Values.blank(type, 2), 0, got, 0, 2, what + ": before the offset");
            Values.equal(type, Values.blank(type, capacity - 5 + 3), 0, got, 2 + 5, capacity - 5 + 3, what + ": after the elements");

            Check.equal(0, status.getSource().getRank(), what + ": the source");
            Check.equal(0, status.getRank(), what + ": the rank");
            Check.equal(tag, status.getTag(), what + ": the tag");

            if(type == MPI.OBJECT)
                Check.equal(5, status.getNumObj(), what + ": the objects");
            else
                Check.equal(5 * SIZE[index], status.getBytes(), what + ": the bytes");

            // The request is complete: asking again gives the same answer
            Status again = receive.iwait();

            Check.equal(tag, again.getTag(), what + ": the tag after waiting twice");
        }
    }

    private static Request irecv(Object got, int offset, int capacity, int match, int tag) throws Exception
    {
        ProcessID source = match == 1 ? Device.ANY_PID : Devices.pid(0);
        int wanted = match == 2 ? Device.ANY_TAG : tag;

        return Devices.device.irecv(got, offset, capacity, source, wanted, CONTEXT, null);
    }

    private static Status poll(Request receive, String what) throws Exception
    {
        long limit = System.nanoTime() + 20_000_000_000L;
        Status status;

        while((status = receive.itest()) == null)
            Check.that(System.nanoTime() < limit, what + ": the receive completes");

        return status;
    }
}
