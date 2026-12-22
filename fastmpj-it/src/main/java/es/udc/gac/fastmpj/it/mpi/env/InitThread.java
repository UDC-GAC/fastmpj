package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Initialization with threads (MPI-2.0 12.4.3, {@code MPI_INIT_THREAD}, {@code MPI_QUERY_THREAD}): the levels of thread
 * support are ordered {@code SINGLE < FUNNELED < SERIALIZED < MULTIPLE}, {@code Init_thread} initializes the library
 * (as {@code Init} does) and returns one of them, {@code queryThread} returns the same level, and the thread that
 * called {@code Init_thread} is the main thread.
 */
@MpiProgram(np = {1, 2})
public class InitThread
{
    public static void main(String[] args) throws Exception
    {
        Check.that(MPI.THREAD_SINGLE < MPI.THREAD_FUNNELED, "THREAD_SINGLE is not lower than THREAD_FUNNELED");
        Check.that(MPI.THREAD_FUNNELED < MPI.THREAD_SERIALIZED, "THREAD_FUNNELED is not lower than THREAD_SERIALIZED");
        Check.that(MPI.THREAD_SERIALIZED < MPI.THREAD_MULTIPLE, "THREAD_SERIALIZED is not lower than THREAD_MULTIPLE");

        int provided = MPI.Init_thread(args, MPI.THREAD_MULTIPLE);

        Check.that(MPI.Initialized(), "MPI.Initialized() after MPI.Init_thread is false");
        Check.that(provided >= MPI.THREAD_SINGLE && provided <= MPI.THREAD_MULTIPLE, "the level provided, " + provided + ", is not a level of thread support");
        Check.equal(provided, MPI.queryThread(), "MPI.queryThread() is the level that Init_thread provided");
        Check.that(MPI.Is_thread_main(), "the thread that called MPI.Init_thread is not the main thread");

        Check.done();
        MPI.Finalize();
    }
}
