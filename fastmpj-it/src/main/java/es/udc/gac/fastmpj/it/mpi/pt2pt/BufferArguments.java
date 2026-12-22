package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIErrBuffer;
import mpi.MPIErrCount;
import mpi.MPIErrType;
import mpi.MPIException;

/**
 * The buffer arguments of a message (mpiJava 1.2 3.2: the buffer has to be an array, "if the datatype argument represents an MPI basic type, its value must agree with the element type of buf; if
 * datatype represents an MPI derived type, its base type must agree"). Every operation that sends or receives a message throws an exception, before anything is sent, if the datatype is null
 * ({@code MPIErrType}), if the buffer is null or is not an array ({@code MPIErrBuffer}), if the elements of the array are not of the base type of the datatype ({@code MPIErrType}: an {@code int[]}
 * with {@code MPI.DOUBLE}, a {@code Object[]} with {@code MPI.INT}, an {@code int[]} with {@code MPI.OBJECT}, a {@code long[]} with a derived type of ints...), if the count is negative
 * ({@code MPIErrCount}) or if the items do not fit in the array from the offset ({@code MPIErrBuffer}, also with a negative offset and with a derived type), or, in a send, if an object of an {@code MPI.OBJECT} buffer is not {@code Serializable} ({@code MPIErrType}). The arrays of any reference type
 * ({@code String[]}, {@code int[][]}) are good buffers for {@code MPI.OBJECT}. {@code Pack} and {@code Unpack} take the same buffer. Rank 0 and rank 1 provoke every error against each other; nothing arrives (a {@code Sendrecv} with a send that is wrong has not posted its receive either), and a message that is valid arrives afterwards.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class BufferArguments
{
    private interface Call
    {
        void run(Object buf, int offset, int count, Datatype type, int peer) throws Exception;
    }

    private static final String[] NAMES = {"Send", "Ssend", "Rsend", "Bsend", "Isend", "Issend", "Irsend", "Ibsend", "Recv", "Irecv", "Sendrecv (send side)", "Sendrecv (receive side)",
            "Sendrecv_replace"};

    private static Call[] calls()
    {
        int[] other = new int[8];

        return new Call[] {(b, o, c, t, p) -> MPI.COMM_WORLD.Send(b, o, c, t, p, 1), (b, o, c, t, p) -> MPI.COMM_WORLD.Ssend(b, o, c, t, p, 1),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Rsend(b, o, c, t, p, 1), (b, o, c, t, p) -> MPI.COMM_WORLD.Bsend(b, o, c, t, p, 1),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Isend(b, o, c, t, p, 1), (b, o, c, t, p) -> MPI.COMM_WORLD.Issend(b, o, c, t, p, 1),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Irsend(b, o, c, t, p, 1), (b, o, c, t, p) -> MPI.COMM_WORLD.Ibsend(b, o, c, t, p, 1),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Recv(b, o, c, t, p, 1), (b, o, c, t, p) -> MPI.COMM_WORLD.Irecv(b, o, c, t, p, 1),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Sendrecv(b, o, c, t, p, 1, other, 0, 1, MPI.INT, p, 2),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Sendrecv(other, 0, 1, MPI.INT, p, 3, b, o, c, t, p, 4),
                (b, o, c, t, p) -> MPI.COMM_WORLD.Sendrecv_replace(b, o, c, t, p, 5, p, 6)};
    }

    private static void expect(Class<? extends MPIException> expected, String what, Call call, Object buf, int offset, int count, Datatype type, int peer) throws Exception
    {
        try
        {
            call.run(buf, offset, count, type, peer);
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == expected, what + ": expected " + expected.getSimpleName() + " and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }

        Check.fail(what + ": no exception was thrown");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank(), peer = 1 - rank;
        Call[] calls = calls();
        Datatype pairs = Datatype.Contiguous(2, MPI.INT), gaps = Datatype.Vector(2, 1, 2, MPI.INT), objects = Datatype.Vector(2, 1, 2, MPI.OBJECT);

        pairs.Commit();
        gaps.Commit();
        objects.Commit();

        MPI.Buffer_attach(new byte[4096]);

        for(int i = 0; i < calls.length; i++)
        {
            String name = NAMES[i];
            Call call = calls[i];

            expect(MPIErrType.class, name + " with a null datatype", call, new int[4], 0, 1, null, peer);
            expect(MPIErrBuffer.class, name + " with a null buffer", call, null, 0, 1, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with a buffer that is not an array", call, "text", 0, 1, MPI.INT, peer);

            expect(MPIErrType.class, name + " of a double[] as MPI.INT", call, new double[4], 0, 1, MPI.INT, peer);
            expect(MPIErrType.class, name + " of an int[] as MPI.DOUBLE", call, new int[4], 0, 1, MPI.DOUBLE, peer);
            expect(MPIErrType.class, name + " of an int[] as MPI.BYTE", call, new int[4], 0, 1, MPI.BYTE, peer);
            expect(MPIErrType.class, name + " of an int[] as MPI.OBJECT", call, new int[4], 0, 1, MPI.OBJECT, peer);
            expect(MPIErrType.class, name + " of an Object[] as MPI.INT", call, new Object[4], 0, 1, MPI.INT, peer);
            expect(MPIErrType.class, name + " of an int[][] as MPI.INT", call, new int[4][2], 0, 1, MPI.INT, peer);
            expect(MPIErrType.class, name + " of a long[] as a contiguous type of ints", call, new long[4], 0, 1, pairs, peer);
            expect(MPIErrType.class, name + " of a long[] as a vector type of ints", call, new long[8], 0, 1, gaps, peer);
            expect(MPIErrType.class, name + " of an int[] as a vector type of objects", call, new int[8], 0, 1, objects, peer);

            expect(MPIErrCount.class, name + " with a negative count", call, new int[4], 0, -1, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with a negative offset", call, new int[4], -1, 1, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with more items than the array has", call, new int[4], 0, 5, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with the items past the end of the array", call, new int[4], 3, 2, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with an offset past the end of the array", call, new int[4], 5, 0, MPI.INT, peer);
            expect(MPIErrBuffer.class, name + " with too few elements for a contiguous type", call, new int[3], 0, 2, pairs, peer);
            expect(MPIErrBuffer.class, name + " with too few elements for a vector type", call, new int[4], 0, 2, gaps, peer);
            expect(MPIErrBuffer.class, name + " of objects with too few elements", call, new Object[1], 0, 2, MPI.OBJECT, peer);

            // An object that is not Serializable does not fit MPI.OBJECT. It is found when the message is serialized, which Sendrecv and Sendrecv_replace do after they have posted
            // the receive, and a posted receive cannot be cancelled yet, so they are left out: the receive would take the message that follows
            if(i < 8)
            {
                expect(MPIErrType.class, name + " of an object that is not Serializable", call, new Object[] {new Object()}, 0, 1, MPI.OBJECT, peer);
                expect(MPIErrType.class, name + " of objects, the second one not Serializable", call, new Object[] {"fine", new Object()}, 0, 2, MPI.OBJECT, peer);
            }
        }

        // A Sendrecv with a send that is wrong has not posted its receive (tag 2 from the peer): if it had, it would take this message and the Recv would never return
        MPI.COMM_WORLD.Send(new int[] {9}, 0, 1, MPI.INT, peer, 2);

        int[] late = new int[1];

        MPI.COMM_WORLD.Recv(late, 0, 1, MPI.INT, peer, 2);
        Check.equal(9, late[0], "the message that no receive of a failed Sendrecv took");

        // Pack and Unpack take the same buffer as a message does
        expect(MPIErrType.class, "Pack of a double[] as MPI.INT", (b, o, c, t, p) -> MPI.COMM_WORLD.Pack(b, o, c, t, new byte[64], 0), new double[4], 0, 1, MPI.INT, peer);
        expect(MPIErrType.class, "Pack with a null datatype", (b, o, c, t, p) -> MPI.COMM_WORLD.Pack(b, o, c, t, new byte[64], 0), new int[4], 0, 1, null, peer);
        expect(MPIErrBuffer.class, "Pack of a null buffer", (b, o, c, t, p) -> MPI.COMM_WORLD.Pack(b, o, c, t, new byte[64], 0), null, 0, 1, MPI.INT, peer);
        expect(MPIErrCount.class, "Pack with a negative count", (b, o, c, t, p) -> MPI.COMM_WORLD.Pack(b, o, c, t, new byte[64], 0), new int[4], 0, -1, MPI.INT, peer);
        expect(MPIErrType.class, "Unpack into a double[] as MPI.INT", (b, o, c, t, p) -> MPI.COMM_WORLD.Unpack(new byte[64], 0, b, o, c, t), new double[4], 0, 1, MPI.INT, peer);
        expect(MPIErrType.class, "Unpack with a null datatype", (b, o, c, t, p) -> MPI.COMM_WORLD.Unpack(new byte[64], 0, b, o, c, t), new int[4], 0, 1, null, peer);
        expect(MPIErrBuffer.class, "Unpack into a null buffer", (b, o, c, t, p) -> MPI.COMM_WORLD.Unpack(new byte[64], 0, b, o, c, t), null, 0, 1, MPI.INT, peer);
        expect(MPIErrBuffer.class, "Unpack into an array that is too short", (b, o, c, t, p) -> MPI.COMM_WORLD.Unpack(new byte[64], 0, b, o, c, t), new int[2], 0, 3, MPI.INT, peer);

        // What is valid still works: the arrays of any class of objects are buffers of MPI.OBJECT, and an array of the right type with an offset and a count of zero is accepted
        if(rank == 0)
        {
            MPI.COMM_WORLD.Send(new String[] {"a", "b", "c"}, 1, 2, MPI.OBJECT, 1, 10);
            MPI.COMM_WORLD.Send(new int[][] {{1}, {2, 3}}, 0, 2, MPI.OBJECT, 1, 11);
            MPI.COMM_WORLD.Send(new int[4], 4, 0, MPI.INT, 1, 12);
        }
        else
        {
            Object[] strings = new Object[3], arrays = new Object[2];

            MPI.COMM_WORLD.Recv(strings, 1, 2, MPI.OBJECT, 0, 10);
            MPI.COMM_WORLD.Recv(arrays, 0, 2, MPI.OBJECT, 0, 11);
            MPI.COMM_WORLD.Recv(new int[4], 4, 0, MPI.INT, 0, 12);
            Check.equal(new Object[] {null, "b", "c"}, strings, "the strings that were received");
            Check.equal(new int[] {2, 3}, arrays[1], "the second array that was received");
        }

        MPI.Buffer_detach();

        Check.done();
        MPI.Finalize();
    }
}
