package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;

/**
 * {@code ERRORS_ARE_FATAL} (MPI-1.3 7.2: the handler aborts the program on all the processes, as {@code MPI_ABORT} would): an
 * invalid call on a communicator that has it ends the whole job, and nobody is left waiting for the process that failed. The
 * other communicators keep their own error handler, so an invalid call on one that returns the errors is only an exception. The
 * job ends with exit code 15 (the code that FastMPJ aborts with, see {@code Comm}) and without {@code PASSED}; the process that was not in error waits in a barrier.
 */
@MpiProgram(np = {2, 3}, exitCode = 15, timeoutSeconds = 30)
public class ErrhandlerFatal
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();
        dup.Errorhandler_set(MPI.ERRORS_ARE_FATAL);

        try
        {
            MPI.COMM_WORLD.Send(new int[1], 0, 1, MPI.INT, MPI.COMM_WORLD.Size(), 0);
            Check.fail("a send to a rank that does not exist was accepted");
        }
        catch(MPIException e)
        {
            // The error handler of COMM_WORLD returns the errors: the job goes on
        }

        MPI.COMM_WORLD.Barrier();

        if(MPI.COMM_WORLD.Rank() == MPI.COMM_WORLD.Size() - 1)
        {
            dup.Send(new int[1], 0, 1, MPI.INT, dup.Size(), 0);
            Check.fail("the error was returned instead of ending the job");
        }

        // The others wait for the one that failed: they never leave this barrier unless the job is aborted
        dup.Barrier();

        Check.fail("the job was not aborted");
    }
}
