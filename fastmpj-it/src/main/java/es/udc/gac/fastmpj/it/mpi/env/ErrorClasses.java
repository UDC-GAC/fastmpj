package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Cartcomm;
import mpi.Comm;
import mpi.MPI;
import mpi.MPIErrArg;
import mpi.MPIErrBuffer;
import mpi.MPIErrComm;
import mpi.MPIErrDims;
import mpi.MPIErrOther;
import mpi.MPIErrRank;
import mpi.MPIErrTruncate;
import mpi.MPIErrType;
import mpi.MPIException;
import mpi.Request;

/**
 * The class of the exception that each error of a communicator throws (mpiJava 1.2 7.3, with the meaning of MPI-1.3 7.3): a destination or a source that is not a rank of the communicator is
 * {@code MPIErrRank} (a persistent request checks its arguments when it is started), a buffer that is null or cannot be used is {@code MPIErrBuffer}, a communicator that has been freed is {@code MPIErrComm}, a datatype that the operation does not accept
 * is {@code MPIErrType}, the wrong dimensions of a grid are {@code MPIErrDims}, any other wrong argument is {@code MPIErrArg}, a message that is longer than the receive is
 * {@code MPIErrTruncate} (also when the receive is waited for, and the next message is not affected) and calling {@code Init} twice is {@code MPIErrOther}. Every one of them is an
 * {@code MPIException} too. The errors of groups, datatypes and operations, which need no communicator, are in the unit test {@code MPIErrorClassesTest}.
 */
@MpiProgram(np = {2})
public class ErrorClasses
{
    private interface Action
    {
        void run() throws Exception;
    }

    private static void expect(Class<? extends MPIException> expected, String what, Action action) throws Exception
    {
        try
        {
            action.run();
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

        int rank = MPI.COMM_WORLD.Rank();
        int[] data = new int[4];

        for(int bad : new int[] {-5, 2, 100})
        {
            expect(MPIErrRank.class, "Send to " + bad, () -> MPI.COMM_WORLD.Send(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Ssend to " + bad, () -> MPI.COMM_WORLD.Ssend(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Rsend to " + bad, () -> MPI.COMM_WORLD.Rsend(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Isend to " + bad, () -> MPI.COMM_WORLD.Isend(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Ibsend to " + bad, () -> MPI.COMM_WORLD.Ibsend(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Start of a Send_init to " + bad, () -> MPI.COMM_WORLD.Send_init(data, 0, 1, MPI.INT, bad, 1).Start());
        }

        for(int bad : new int[] {-5, 2, 100})
        {
            expect(MPIErrRank.class, "Recv from " + bad, () -> MPI.COMM_WORLD.Recv(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Irecv from " + bad, () -> MPI.COMM_WORLD.Irecv(data, 0, 1, MPI.INT, bad, 1));
            expect(MPIErrRank.class, "Start of a Recv_init from " + bad, () -> MPI.COMM_WORLD.Recv_init(data, 0, 1, MPI.INT, bad, 1).Start());
        }

        expect(MPIErrBuffer.class, "Send of a null buffer", () -> MPI.COMM_WORLD.Send(null, 0, 1, MPI.INT, 1 - rank, 2));
        expect(MPIErrBuffer.class, "Recv into a null buffer", () -> MPI.COMM_WORLD.Recv(null, 0, 1, MPI.INT, 1 - rank, 2));
        expect(MPIErrBuffer.class, "Bsend with no buffer attached", () -> MPI.COMM_WORLD.Bsend(data, 0, 1, MPI.INT, 1 - rank, 3));
        expect(MPIErrBuffer.class, "attaching a null buffer", () -> MPI.Buffer_attach((byte[]) null));

        MPI.Buffer_attach(new byte[8]);
        expect(MPIErrBuffer.class, "Bsend of more than the attached buffer holds", () -> MPI.COMM_WORLD.Bsend(data, 0, 4, MPI.INT, 1 - rank, 3));
        expect(MPIErrBuffer.class, "attaching a second buffer", () -> MPI.Buffer_attach(new byte[8]));
        MPI.Buffer_detach();

        // MPI.PACKED is a type of bytes (mpiJava 1.2 3.2): an array of int is not a buffer of it
        expect(MPIErrType.class, "Pack of an int array as MPI.PACKED", () -> MPI.COMM_WORLD.Pack(data, 0, 1, MPI.PACKED, new byte[16], 0));
        expect(MPIErrType.class, "Unpack into an int array as MPI.PACKED", () -> MPI.COMM_WORLD.Unpack(new byte[16], 0, data, 0, 1, MPI.PACKED));
        // The error of the datatype keeps its class when it goes through Pack and Unpack
        expect(MPIErrBuffer.class, "Pack of more items than the array has", () -> MPI.COMM_WORLD.Pack(data, 0, 8, MPI.INT, new byte[64], 0));
        expect(MPIErrBuffer.class, "Pack into too few bytes", () -> MPI.COMM_WORLD.Pack(data, 0, 4, MPI.INT, new byte[2], 0));
        expect(MPIErrBuffer.class, "Unpack of too few bytes", () -> MPI.COMM_WORLD.Unpack(new byte[2], 0, data, 0, 4, MPI.INT));
        expect(MPIErrType.class, "Pack_size of MPI.OBJECT", () -> MPI.COMM_WORLD.Pack_size(1, MPI.OBJECT));

        expect(MPIErrArg.class, "Attr_get of a key that does not exist", () -> MPI.COMM_WORLD.Attr_get(12345));
        expect(MPIErrArg.class, "Errorhandler_set(null)", () -> MPI.COMM_WORLD.Errorhandler_set(null));

        Comm freed = (Comm) MPI.COMM_WORLD.clone();

        freed.Free();
        expect(MPIErrComm.class, "Attr_get of a communicator that has been freed", () -> freed.Attr_get(MPI.TAG_UB));

        expect(MPIErrDims.class, "Create_cart with a negative dimension", () -> MPI.COMM_WORLD.Create_cart(new int[] {-1, 2}, new boolean[] {false, false}, false));
        expect(MPIErrArg.class, "Create_cart with dimensions and periods of different lengths", () -> MPI.COMM_WORLD.Create_cart(new int[] {2}, new boolean[] {false, false}, false));
        expect(MPIErrArg.class, "Create_cart with a grid that is bigger than the communicator", () -> MPI.COMM_WORLD.Create_cart(new int[] {3}, new boolean[] {false}, false));
        expect(MPIErrArg.class, "Create_graph with more nodes than the communicator has", () -> MPI.COMM_WORLD.Create_graph(new int[] {1, 2, 3}, new int[] {1, 0, 0}, false));
        expect(MPIErrDims.class, "Dims_create with a negative dimension", () -> Cartcomm.Dims_create(2, new int[] {-1}));

        expect(MPIErrOther.class, "a second Init", () -> MPI.Init(args));

        truncation(rank);

        Check.done();
        MPI.Finalize();
    }

    /** The message is longer than the receive: the error is the receive's (also when it is waited for), and the message that follows is received as it was sent. */
    private static void truncation(int rank) throws Exception
    {
        if(rank == 0)
        {
            MPI.COMM_WORLD.Send(new int[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, 0, 10, MPI.INT, 1, 20);
            MPI.COMM_WORLD.Send(new int[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, 0, 10, MPI.INT, 1, 21);
            MPI.COMM_WORLD.Send(new int[] {42}, 0, 1, MPI.INT, 1, 22);
        }
        else
        {
            expect(MPIErrTruncate.class, "Recv of a message that is longer than the buffer", () -> MPI.COMM_WORLD.Recv(new int[5], 0, 5, MPI.INT, 0, 20));
            expect(MPIErrTruncate.class, "Wait of an Irecv of a message that is longer than the buffer", () ->
            {
                Request request = MPI.COMM_WORLD.Irecv(new int[5], 0, 5, MPI.INT, 0, 21);

                request.Wait();
            });

            int[] next = new int[1];

            MPI.COMM_WORLD.Recv(next, 0, 1, MPI.INT, 0, 22);
            Check.equal(42, next[0], "the message after the truncated ones");
        }
    }
}
