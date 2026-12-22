package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.MPIErrType;
import mpi.MPIException;
import mpi.Status;

/**
 * Getting the count from a status (MPI-1.1 3.2.5, {@code MPI_GET_COUNT}): it is the number of elements of the datatype that
 * was asked about that the message has, so the same message of 7 doubles has 7 doubles, 14 ints (it is 56 bytes) or 56
 * bytes; if the message is not a whole number of elements of that type the answer is {@code UNDEFINED}; for objects
 * it is the number of objects; a null datatype is an {@code MPIErrType}. Every even rank sends to the next one.
 */
@MpiProgram(np = {2, 4})
public class StatusCount
{
    private interface Call
    {
        void run() throws Exception;
    }

    private static void rejectsNullType(String what, Call call) throws Exception
    {
        try
        {
            call.run();
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == MPIErrType.class, what + " with a null datatype: expected MPIErrType and got " + e.getClass().getSimpleName());
            return;
        }
        catch(RuntimeException e)
        {
            Check.fail(what + " with a null datatype threw " + e);
        }

        Check.fail(what + " with a null datatype: no exception was thrown");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        if(rank % 2 == 0)
        {
            MPI.COMM_WORLD.Send(Values.make(MPI.DOUBLE, 7, 1), 0, 7, MPI.DOUBLE, peer, 1);
            MPI.COMM_WORLD.Send(Values.make(MPI.BYTE, 3, 2), 0, 3, MPI.BYTE, peer, 2);
            MPI.COMM_WORLD.Send(Values.make(MPI.OBJECT, 4, 3), 0, 4, MPI.OBJECT, peer, 3);
            MPI.COMM_WORLD.Send(Values.make(MPI.INT, 0, 4), 0, 0, MPI.INT, peer, 4);
        }
        else
        {
            Status doubles = MPI.COMM_WORLD.Recv(new double[10], 0, 10, MPI.DOUBLE, peer, 1);

            Check.equal(7L, doubles.Get_count(MPI.DOUBLE), "7 doubles asked as DOUBLE");
            Check.equal(14L, doubles.Get_count(MPI.INT), "7 doubles asked as INT");
            Check.equal(56L, doubles.Get_count(MPI.BYTE), "7 doubles asked as BYTE");

            Status bytes = MPI.COMM_WORLD.Recv(new byte[10], 0, 10, MPI.BYTE, peer, 2);

            Check.equal(3L, bytes.Get_count(MPI.BYTE), "3 bytes asked as BYTE");
            Check.equal(MPI.UNDEFINED, bytes.Get_count(MPI.INT), "3 bytes asked as INT (not a whole number of ints)");
            Check.equal(MPI.UNDEFINED, bytes.Get_count(MPI.DOUBLE), "3 bytes asked as DOUBLE (not a whole number of doubles)");

            Status objects = MPI.COMM_WORLD.Recv(new Object[10], 0, 10, MPI.OBJECT, peer, 3);

            Check.equal(4L, objects.Get_count(MPI.OBJECT), "4 objects asked as OBJECT");

            Status empty = MPI.COMM_WORLD.Recv(new int[10], 0, 10, MPI.INT, peer, 4);

            Check.equal(0L, empty.Get_count(MPI.INT), "an empty message asked as INT");
            Check.equal(0L, empty.Get_count(MPI.BYTE), "an empty message asked as BYTE");

            // A null datatype is an MPIErrType, as in every call that takes one (MPI-1.3 7.3; mpiJava 1.2 7.3)
            rejectsNullType("Get_count", () -> doubles.Get_count(null));
            rejectsNullType("Get_elements", () -> doubles.Get_elements(null));
        }

        Check.done();
        MPI.Finalize();
    }
}
