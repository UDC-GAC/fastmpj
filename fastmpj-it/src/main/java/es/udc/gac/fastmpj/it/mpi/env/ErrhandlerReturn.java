package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Comm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;

/**
 * {@code ERRORS_RETURN} (MPI-1.3 7.2; mpiJava 1.2 7.2: the wrapper throws an exception): an invalid call is an {@code MPIException} that
 * the caller can catch and the process goes on, with the error handler that is the default of FastMPJ and with the one that is set. The
 * error handler is the one of the communicator that is used, so the others are not changed by it.
 */
@MpiProgram(np = {1, 2})
public class ErrhandlerReturn
{
    private static void invalidSend(Comm comm, String what) throws Exception
    {
        try
        {
            comm.Send(new int[1], 0, 1, MPI.INT, comm.Size(), 0);
            Check.fail(what + ": a send to a rank that does not exist was accepted");
        }
        catch(MPIException e)
        {
            Check.that(e.getMessage() != null && e.getMessage().contains("Send"), what + ": the message does not say what failed: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        invalidSend(MPI.COMM_WORLD, "default");

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_RETURN);
        invalidSend(MPI.COMM_WORLD, "ERRORS_RETURN");

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();
        dup.Errorhandler_set(MPI.ERRORS_ARE_FATAL);
        invalidSend(MPI.COMM_WORLD, "COMM_WORLD after the error handler of a duplicate was changed");

        dup.Errorhandler_set(MPI.ERRORS_RETURN);
        invalidSend(dup, "the duplicate");

        Check.done();
        MPI.Finalize();
    }
}
