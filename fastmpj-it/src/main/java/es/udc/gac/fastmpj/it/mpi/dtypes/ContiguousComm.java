package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Messages of a contiguous type (MPI-1.3 3.12.5 and 3.13, mpiJava 1.2 3.12): a send of {@code count} items is the send of the concatenation of {@code count}
 * copies of the type, items are taken one extent apart from the offset of the buffer and the elements of a message of any type that has the same
 * signature (example 3.28: 4 floats, 2 of the type of 2, 1 of the type of 2 of those, 1 of the type of 4) match each other; a message that is not
 * a whole number of items is received, {@code Get_elements} says how many elements it has and {@code Get_count} says {@code MPI_UNDEFINED};
 * {@code Probe}, nonblocking operations, and {@code Pack} and {@code Unpack} (also between a type and its elements) work with the type too.
 */
@MpiProgram(np = {2})
public class ContiguousComm
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Datatype base : Values.TYPES)
            for(int k : new int[] {1, 2, 5})
            {
                Datatype type = Datatype.Contiguous(k, base);

                type.Commit();

                for(int count : new int[] {1, 3})
                    Types.transfer("a contiguous type of " + k, type, Model.contiguous(k, Model.basic()), base, count);

                Datatype nested = Datatype.Contiguous(2, type);

                nested.Commit();
                Types.transfer("a contiguous type of 2 of " + k, nested, Model.contiguous(2, Model.contiguous(k, Model.basic())), base, 2);
            }

        matching();
        partial();
        probeAndNonblocking();
        pack();

        Check.done();
        MPI.Finalize();
    }

    /** Example 3.28: each send matches each receive. */
    private static void matching() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type2 = Datatype.Contiguous(2, MPI.FLOAT), type4 = Datatype.Contiguous(4, MPI.FLOAT), type22 = Datatype.Contiguous(2, type2);

        type2.Commit();
        type4.Commit();
        type22.Commit();

        Datatype[] types = {MPI.FLOAT, type2, type22, type4};
        int[] counts = {4, 2, 1, 1};
        float[] a = {1.5f, 2.5f, 3.5f, 4.5f};

        for(int s = 0; s < 4; s++)
            for(int r = 0; r < 4; r++)
            {
                int tag = 100 + s * 4 + r;

                if(rank == 0)
                    MPI.COMM_WORLD.Send(a, 0, counts[s], types[s], 1, tag);
                else if(rank == 1)
                {
                    float[] b = new float[4];
                    Status status = MPI.COMM_WORLD.Recv(b, 0, counts[r], types[r], 0, tag);

                    Check.equal(a, b, "a send of " + counts[s] + " items of the type " + s + " received as " + counts[r] + " items of the type " + r);
                    Check.equal(4, status.Get_elements(types[r]), "the elements of that message");
                }
            }
    }

    private static void partial() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype pair = Datatype.Contiguous(2, MPI.FLOAT);

        pair.Commit();

        if(rank == 0)
        {
            MPI.COMM_WORLD.Send(new float[] {1, 2, 3, 4, 5}, 0, 5, MPI.FLOAT, 1, 1);
            MPI.COMM_WORLD.Send(new float[] {1, 2, 3, 4, 5, 6}, 0, 6, MPI.FLOAT, 1, 2);
            MPI.COMM_WORLD.Send(new float[0], 0, 0, MPI.FLOAT, 1, 3);
        }
        else if(rank == 1)
        {
            float[] b = new float[8];
            Status five = MPI.COMM_WORLD.Recv(b, 0, 4, pair, 0, 1);

            Check.equal(5, five.Get_elements(pair), "the elements of 5 floats received as pairs");
            Check.equal(MPI.UNDEFINED, five.Get_count(pair), "the count of 5 floats received as pairs");
            Check.equal(new float[] {1, 2, 3, 4, 5, 0, 0, 0}, b, "the 5 floats that were received as pairs");
            Check.equal(5, five.Get_count(MPI.FLOAT), "the count of 5 floats as floats");

            Status six = MPI.COMM_WORLD.Recv(new float[8], 0, 4, pair, 0, 2);

            Check.equal(6, six.Get_elements(pair), "the elements of 6 floats received as pairs");
            Check.equal(3, six.Get_count(pair), "the count of 6 floats received as pairs");

            Status none = MPI.COMM_WORLD.Recv(new float[8], 0, 4, pair, 0, 3);

            Check.equal(0, none.Get_elements(pair), "the elements of an empty message");
            Check.equal(0, none.Get_count(pair), "the count of an empty message");
        }
    }

    private static void probeAndNonblocking() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype triple = Datatype.Contiguous(3, MPI.INT);

        triple.Commit();

        int[] data = {1, 2, 3, 4, 5, 6, 7, 8, 9};

        if(rank == 0)
        {
            Request a = MPI.COMM_WORLD.Isend(data, 0, 3, triple, 1, 1);
            Request b = MPI.COMM_WORLD.Isend(data, 3, 2, triple, 1, 2);

            MPI.COMM_WORLD.Ssend(data, 0, 1, triple, 1, 3);
            Request.Waitall(new Request[] {a, b});
        }
        else if(rank == 1)
        {
            Status probed = MPI.COMM_WORLD.Probe(0, 1);

            Check.equal(3, probed.Get_count(triple), "the count of a probed message of 3 items of 3 ints");
            Check.equal(9, probed.Get_elements(triple), "the elements of a probed message of 3 items of 3 ints");

            int[] got = new int[14];
            Request first = MPI.COMM_WORLD.Irecv(got, 1, 4, triple, 0, 1);
            Status status = first.Wait();

            Check.equal(3, status.Get_count(triple), "the count of a message that was received with Irecv");
            Check.equal(new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 0, 0, 0}, got, "what Irecv received into an offset");

            int[] second = new int[10];
            MPI.COMM_WORLD.Recv(second, 2, 2, triple, 0, 2);
            Check.equal(new int[] {0, 0, 4, 5, 6, 7, 8, 9, 0, 0}, second, "what Recv received of two items");

            int[] third = new int[3];
            MPI.COMM_WORLD.Recv(third, 0, 1, triple, 0, 3);
            Check.equal(new int[] {1, 2, 3}, third, "what Recv received of a Ssend");
        }
    }

    private static void pack() throws Exception
    {
        Datatype triple = Datatype.Contiguous(3, MPI.INT);

        triple.Commit();

        int[] data = {0, 1, 2, 3, 4, 5, 6, 7};
        int bound = MPI.COMM_WORLD.Pack_size(2, triple);
        byte[] packed = new byte[bound + 16];

        int position = MPI.COMM_WORLD.Pack(data, 1, 2, triple, packed, 0);

        Check.that(position > 0 && position <= bound, "Pack moved the position to " + position + " and Pack_size said at most " + bound);

        // The same message packed as ints takes the same space, and unpacking it in either form gives the elements
        byte[] again = new byte[bound + 16];

        Check.equal(position, MPI.COMM_WORLD.Pack(data, 1, 6, MPI.INT, again, 0), "the position after packing 6 ints and 2 items of 3 ints");

        int[] ints = new int[8];
        int end = MPI.COMM_WORLD.Unpack(packed, 0, ints, 1, 6, MPI.INT);

        Check.equal(position, end, "the position after unpacking 6 ints");
        Check.equal(new int[] {0, 1, 2, 3, 4, 5, 6, 0}, ints, "the ints that were unpacked");

        int[] items = new int[8];

        Check.equal(position, MPI.COMM_WORLD.Unpack(again, 0, items, 1, 2, triple), "the position after unpacking 2 items of 3 ints");
        Check.equal(new int[] {0, 1, 2, 3, 4, 5, 6, 0}, items, "the ints that were unpacked as items");
    }
}
