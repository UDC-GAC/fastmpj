package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;

/**
 * A process that enters the broadcast late only holds up the processes that receive from it (it is a tree, not a chain): the
 * root of {@code Bcast} sends to the heads of the sub-trees without waiting for one to complete before it starts the next, so the
 * processes of the other sub-trees get the message while rank 2 is still asleep. With 8 processes and a span of 4, the FaT algorithm
 * of the root (rank 0) sends to the ranks 2, 4 and 6, and the ranks 3, 5 and 7 receive from those. The message is large enough for
 * the rendezvous protocol, in which a send only completes when the receive has been posted.
 */
@MpiProgram(np = {8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "bcast", values = {5}, np = {8}))
public class BcastLateRank
{
    private static final int LATE = 2, COUNT = 1 << 20;
    private static final long LATE_MILLIS = 4000, LIMIT_MILLIS = 2500;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(8);

        int rank = MPI.COMM_WORLD.Rank();
        Object expected = Values.make(MPI.INT, COUNT, 7);
        Object buffer = rank == 0 ? Values.make(MPI.INT, COUNT, 7) : Values.blank(MPI.INT, COUNT);

        MPI.COMM_WORLD.Barrier();

        long start = System.nanoTime();

        if(rank == LATE)
            Thread.sleep(LATE_MILLIS);

        MPI.COMM_WORLD.Bcast(buffer, 0, COUNT, MPI.INT, 0);

        long millis = (System.nanoTime() - start) / 1_000_000;

        Values.equal(MPI.INT, expected, 0, buffer, 0, COUNT, "rank " + rank + ": the elements that were broadcast");

        if(rank >= 4)
            Check.that(millis < LIMIT_MILLIS, "rank " + rank + " took " + millis + " ms to get the broadcast: it waited for rank " + LATE + ", which is not in its sub-tree");

        Check.done();
        MPI.Finalize();
    }
}
