package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIErrOther;
import mpi.MPIException;

/**
 * Start-up and inquiries (MPI-1.1 5.4.1 {@code Comm_rank}/{@code Comm_size}, 7.1.1 {@code Get_processor_name}, 7.4 timers, 7.5
 * {@code Init}/{@code Initialized}/{@code Finalize}; MPI-2.0 8.7 {@code Finalized}): {@code MPI_Initialized} and
 * {@code MPI_Finalized} follow the life of the library ({@code Finalize} does not affect {@code Initialized}, MPI-1.3 7.5, and a call to {@code Init} or {@code Finalize}
 * after that is an {@code MPIErrOther}), every
 * process of {@code COMM_WORLD} has a different rank in {@code [0, size)}, the processor name is not empty, the error
 * handlers exist after {@code Init}, and {@code MPI_Wtime} does not go back.
 */
@MpiProgram(np = {1, 2, 4})
public class InitRankSize
{
    public static void main(String[] args) throws Exception
    {
        Check.that(!MPI.Initialized(), "MPI.Initialized() before MPI.Init is true");

        MPI.Init(args);

        Check.that(MPI.Initialized(), "MPI.Initialized() after MPI.Init is false");
        Check.that(!MPI.Finalized(), "MPI.Finalized() before MPI.Finalize is true");

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        Check.that(size >= 1, "COMM_WORLD size is " + size);
        Check.that(rank >= 0 && rank < size, "rank " + rank + " is not in [0, " + size + ")");

        // A different bit per rank: the sum has all of them set only if every rank in [0, size) is taken exactly once
        int[] bit = {1 << rank};
        int[] all = new int[1];

        MPI.COMM_WORLD.Allreduce(bit, 0, all, 0, 1, MPI.INT, MPI.SUM);
        Check.equal((1 << size) - 1, all[0], "sum of 1 << rank over the processes");

        String name = MPI.Get_processor_name();

        Check.that(name != null && !name.isBlank(), "the processor name is empty");

        double before = MPI.Wtime();
        double after = MPI.Wtime();

        Check.that(after >= before, "MPI.Wtime went back from " + before + " to " + after);
        Check.that(MPI.ERRORS_ARE_FATAL != null && MPI.ERRORS_RETURN != null, "the predefined error handlers do not exist after MPI.Init");

        Check.done();
        MPI.Finalize();

        Check.that(MPI.Finalized(), "MPI.Finalized() after MPI.Finalize is false");
        Check.that(MPI.Initialized(), "MPI.Initialized() after MPI.Finalize is false: Finalize does not affect it");

        expectOther("an Init after Finalize", () -> MPI.Init(args));
        expectOther("a second Finalize", MPI::Finalize);

        Check.that(MPI.Initialized() && MPI.Finalized(), "the failed calls changed the state of the library");
    }

    private interface Action
    {
        void run() throws Exception;
    }

    private static void expectOther(String what, Action action) throws Exception
    {
        try
        {
            action.run();
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == MPIErrOther.class, what + ": expected MPIErrOther and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }

        Check.fail(what + ": no exception was thrown");
    }
}
