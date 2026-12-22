package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;
import mpi.Status;

/**
 * {@code Sendrecv_replace} (MPI-1.3 3.10) with the derived types that are not contiguous: the elements that the items of the type pick from the array are sent, the ones of the message that is
 * received go to the same places, and the rest of the array is as it was. Every rank sends to the one on its right and receives from the one on its left, so the message that arrives has to
 * replace the one that goes while it is on its way; a message so long that the devices use the rendezvous protocol (which reads what is sent after the call has started the receive) must not be
 * damaged by the receive. A shorter message fills the first displacements of the last item and {@code Get_elements} and {@code Get_count} say so (example 3.29). It also works with contiguous
 * types, objects, the null process, and an array that is too short for the items is an error.
 */
@MpiProgram(np = {2, 3}, timeoutSeconds = 120)
public class DerivedSendrecvReplace
{
    /** Pairs of elements with a gap: the displacements 0, 1, 3 and 4 of each item, 5 apart. */
    private static final int[] DISPS = {0, 1, 3, 4};
    private static final int EXTENT = 5, SIZE = 4, OFFSET = 1;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        ring(MPI.INT, 2, 0);
        ring(MPI.OBJECT, 2, 10);
        ring(MPI.DOUBLE, 3, 20);
        // 1 << 16 items are 262144 ints, well over what the devices send at once
        ring(MPI.INT, 1 << 16, 30);
        contiguous(2);
        // Its messages are sent while the receive writes into the array, so what is sent has to be a copy
        contiguous(1 << 16);
        // The neighbour receives long after what it sent has replaced the elements of the array: the message that goes is the one that the array had when the call started
        late(Datatype.Vector(2, 2, 2, MPI.INT), Model.vector(2, 2, 2, Model.basic()), 80);
        late(Datatype.Vector(2, 2, 3, MPI.INT), Model.vector(2, 2, 3, Model.basic()), 82);
        shorter();
        nullProcess();
        shortArray();

        Check.done();
        MPI.Finalize();
    }

    private static int position(int element)
    {
        return OFFSET + (element / SIZE) * EXTENT + DISPS[element % SIZE];
    }

    /** After {@code items} items of the type, a message of the elements that they pick from the array of the rank on the left replaces the ones that the rank had. */
    private static void ring(Datatype base, int items, int tag) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank(), size = MPI.COMM_WORLD.Size();
        int right = (rank + 1) % size, left = (rank + size - 1) % size;
        Datatype type = Datatype.Vector(2, 2, 3, base);
        int room = OFFSET + items * EXTENT + 4;
        Object mine = Values.make(base, room, rank + 1), theirs = Values.make(base, room, left + 1), expected = Values.make(base, room, rank + 1);
        String text = "ring of " + items + " items of a vector of " + Values.name(base);

        type.Commit();

        for(int e = 0; e < items * SIZE; e++)
            Array.set(expected, position(e), Array.get(theirs, position(e)));

        Status status = MPI.COMM_WORLD.Sendrecv_replace(mine, OFFSET, items, type, right, tag, left, tag);

        Values.equal(base, expected, 0, mine, 0, room, text + ": the array after the exchange");
        Check.equal(left, status.source, text + ": source");
        Check.equal(tag, status.tag, text + ": tag");
        Check.equal(items * SIZE, status.Get_elements(type), text + ": Get_elements");
        Check.equal(items, status.Get_count(type), text + ": Get_count");
    }

    /** A type that is a block of elements is exchanged in place as before. */
    private static void contiguous(int items) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank(), size = MPI.COMM_WORLD.Size();
        int right = (rank + 1) % size, left = (rank + size - 1) % size;
        Datatype type = Datatype.Vector(2, 2, 2, MPI.INT);
        int room = 3 + 4 * items + 1;
        int[] mine = (int[]) Values.make(MPI.INT, room, rank + 1), theirs = (int[]) Values.make(MPI.INT, room, left + 1), expected = (int[]) Values.make(MPI.INT, room, rank + 1);

        type.Commit();
        System.arraycopy(theirs, 3, expected, 3, 4 * items);
        MPI.COMM_WORLD.Sendrecv_replace(mine, 3, items, type, right, 40, left, 40);
        Check.equal(expected, mine, "the array after the exchange of " + items + " items of a vector that is a block");
    }

    /**
     * Rank 0 exchanges {@code 1 << 16} items with rank 1, which sends its message first, waits a second (the message has long since replaced the elements in the array of rank 0, and the
     * rendezvous protocol has not read what rank 0 sends) and then receives.
     */
    private static void late(Datatype type, Model model, int tag) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank(), items = 1 << 16;
        int room = OFFSET + items * model.extent() + 4;

        type.Commit();

        if(rank == 0)
        {
            int[] mine = (int[]) Values.make(MPI.INT, room, 1), theirs = (int[]) Values.make(MPI.INT, room, 2), expected = (int[]) Values.make(MPI.INT, room, 1);

            for(int i = 0; i < items; i++)
                for(int d : model.disps)
                    expected[OFFSET + i * model.extent() + d] = theirs[OFFSET + i * model.extent() + d];

            MPI.COMM_WORLD.Sendrecv_replace(mine, OFFSET, items, type, 1, tag, 1, tag + 1);
            Check.equal(expected, mine, "the array after the exchange of " + items + " items with a neighbour that receives late, with " + model.size() + " elements each");
        }
        else if(rank == 1)
        {
            int[] mine = (int[]) Values.make(MPI.INT, room, 1), got = new int[room];

            MPI.COMM_WORLD.Send((int[]) Values.make(MPI.INT, room, 2), OFFSET, items, type, 0, tag + 1);
            Thread.sleep(1000);
            MPI.COMM_WORLD.Recv(got, OFFSET, items, type, 0, tag);

            for(int i = 0; i < items; i++)
                for(int d : model.disps)
                    if(got[OFFSET + i * model.extent() + d] != mine[OFFSET + i * model.extent() + d])
                    {
                        Check.fail("the message of Sendrecv_replace of " + items + " items with " + model.size() + " elements each, received late, has " + got[OFFSET + i * model.extent() + d]
                                + " where the array had " + mine[OFFSET + i * model.extent() + d] + " when the call started (item " + i + ", displacement " + d + ")");

                        return;
                    }
        }
    }

    /** Rank 0 exchanges 2 items of the type with rank 1, which sends it only 6 elements. */
    private static void shorter() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type = Datatype.Vector(2, 2, 3, MPI.INT);

        type.Commit();

        if(rank == 0)
        {
            int[] mine = (int[]) Values.make(MPI.INT, 12, 1), expected = (int[]) Values.make(MPI.INT, 12, 1), message = (int[]) Values.make(MPI.INT, 6, 50);

            for(int e = 0; e < 6; e++)
                expected[position(e)] = message[e];

            Status status = MPI.COMM_WORLD.Sendrecv_replace(mine, OFFSET, 2, type, 1, 50, 1, 51);

            Check.equal(expected, mine, "the array after receiving 6 elements for 2 items of 4");
            Check.equal(6, status.Get_elements(type), "Get_elements of a message of 6 elements received as 2 items of 4");
            Check.equal(MPI.UNDEFINED, status.Get_count(type), "Get_count of a message of 6 elements received as 2 items of 4");
        }
        else if(rank == 1)
        {
            int[] got = new int[8], mine = (int[]) Values.make(MPI.INT, 12, 1);

            // What rank 0 sent is what its array had when the call started
            MPI.COMM_WORLD.Recv(got, 0, 8, MPI.INT, 0, 50);

            for(int e = 0; e < 8; e++)
                Check.equal(mine[position(e)], got[e], "the element " + e + " that Sendrecv_replace sent");

            MPI.COMM_WORLD.Send(Values.make(MPI.INT, 6, 50), 0, 6, MPI.INT, 0, 51);
        }
    }

    /** With the null process on both sides nothing is sent and nothing changes. */
    private static void nullProcess() throws Exception
    {
        Datatype type = Datatype.Vector(2, 2, 3, MPI.INT);
        int[] array = (int[]) Values.make(MPI.INT, 12, 6);

        type.Commit();

        Status status = MPI.COMM_WORLD.Sendrecv_replace(array, OFFSET, 2, type, MPI.PROC_NULL, 60, MPI.PROC_NULL, 60);

        Check.equal((int[]) Values.make(MPI.INT, 12, 6), array, "the array after an exchange with the null process");
        Check.equal(0, status.Get_elements(type), "the elements of an exchange with the null process");
    }

    /** An array that is too short for the items is an error of the call and nothing is sent. */
    private static void shortArray() throws Exception
    {
        Datatype type = Datatype.Vector(2, 2, 3, MPI.INT);
        int peer = (MPI.COMM_WORLD.Rank() + 1) % MPI.COMM_WORLD.Size();

        type.Commit();

        Members.rejects("an exchange of 2 items from an array of 10 at offset 1", () -> MPI.COMM_WORLD.Sendrecv_replace(new int[10], 1, 2, type, peer, 70, peer, 70));
    }
}
