package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Main thread (MPI-2.0 12.4.3, {@code MPI_IS_THREAD_MAIN}): it is true in the thread that called {@code Init} and false
 * in any other thread of the process.
 */
@MpiProgram(np = {1, 2})
public class IsThreadMain
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        boolean[] inOtherThread = new boolean[1];
        Thread other = new Thread(() -> inOtherThread[0] = MPI.Is_thread_main());

        other.start();
        other.join();

        Check.that(MPI.Is_thread_main(), "Is_thread_main is false in the thread that called MPI.Init");
        Check.that(!inOtherThread[0], "Is_thread_main is true in a thread that did not call MPI.Init");

        Check.done();
        MPI.Finalize();
    }
}
