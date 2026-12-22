package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Abort (MPI-1.1 7.5, {@code MPI_ABORT}): one process of the job calls {@code Abort} while the others wait for it in a
 * barrier, and the whole job ends (nobody is left waiting) with the error code as its exit code. Nothing is printed
 * as passed: the job does not reach the end.
 */
@MpiProgram(np = {2, 4}, exitCode = 5, timeoutSeconds = 30)
public class AbortExitCode
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        MPI.COMM_WORLD.Barrier();

        if(MPI.COMM_WORLD.Rank() == MPI.COMM_WORLD.Size() - 1)
            MPI.COMM_WORLD.Abort(5);

        // The others wait for the one that aborted: they never leave this barrier unless the job is aborted
        MPI.COMM_WORLD.Barrier();

        Check.fail("the job was not aborted");
    }
}
