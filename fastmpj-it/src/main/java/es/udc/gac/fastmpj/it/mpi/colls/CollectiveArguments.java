package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIErrOp;
import mpi.MPIErrRoot;
import mpi.MPIException;

/**
 * The arguments of the collective operations that name a process or an operation. A root that is not a rank of the communicator is an {@code MPIErrRoot} (MPI-1.3 7.3, "invalid root") in the
 * operations that have one ({@code Bcast}, {@code Gather}, {@code Gatherv}, {@code Scatter}, {@code Scatterv}, {@code Reduce}) and a reduction operation that is null is an {@code MPIErrOp}
 * ({@code Reduce}, {@code Allreduce}, {@code Reduce_scatter}, {@code Scan}). Every process makes the wrong call and none communicates before the exception, so the next collective operation, with
 * good arguments, is the first message of the communicator.
 */
@MpiProgram(np = {2, 3})
public class CollectiveArguments
{
    private interface Call
    {
        void run(int root) throws Exception;
    }

    private static void expect(Class<? extends MPIException> expected, String what, Call call, int root) throws Exception
    {
        try
        {
            call.run(root);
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
        Check.processes(2, 3);

        int size = MPI.COMM_WORLD.Size();
        int[] in = new int[size], out = new int[size], counts = new int[size], displs = new int[size];

        for(int i = 0; i < size; i++)
        {
            counts[i] = 1;
            displs[i] = i;
        }

        String[] names = {"Bcast", "Gather", "Gatherv", "Scatter", "Scatterv", "Reduce"};
        Call[] calls = {r -> MPI.COMM_WORLD.Bcast(in, 0, 1, MPI.INT, r), r -> MPI.COMM_WORLD.Gather(in, 0, 1, MPI.INT, out, 0, 1, MPI.INT, r),
                r -> MPI.COMM_WORLD.Gatherv(in, 0, 1, MPI.INT, out, 0, counts, displs, MPI.INT, r), r -> MPI.COMM_WORLD.Scatter(in, 0, 1, MPI.INT, out, 0, 1, MPI.INT, r),
                r -> MPI.COMM_WORLD.Scatterv(in, 0, counts, displs, MPI.INT, out, 0, 1, MPI.INT, r), r -> MPI.COMM_WORLD.Reduce(in, 0, out, 0, 1, MPI.INT, MPI.SUM, r)};

        for(int i = 0; i < calls.length; i++)
            for(int root : new int[] {-1, size, size + 5, Integer.MAX_VALUE, Integer.MIN_VALUE})
                expect(MPIErrRoot.class, names[i] + " with the root " + root, calls[i], root);

        String[] reductions = {"Reduce", "Allreduce", "Reduce_scatter", "Scan"};
        Call[] withoutOp = {r -> MPI.COMM_WORLD.Reduce(in, 0, out, 0, 1, MPI.INT, null, 0), r -> MPI.COMM_WORLD.Allreduce(in, 0, out, 0, 1, MPI.INT, null),
                r -> MPI.COMM_WORLD.Reduce_scatter(in, 0, out, 0, counts, MPI.INT, null), r -> MPI.COMM_WORLD.Scan(in, 0, out, 0, 1, MPI.INT, null)};

        for(int i = 0; i < withoutOp.length; i++)
            expect(MPIErrOp.class, reductions[i] + " with a null operation", withoutOp[i], 0);

        // Nothing was sent: the first collective operation with good arguments works, and so does a root at the ends of the range
        for(int root : new int[] {0, size - 1})
        {
            int[] data = {MPI.COMM_WORLD.Rank() == root ? 42 : 0};

            MPI.COMM_WORLD.Bcast(data, 0, 1, MPI.INT, root);
            Check.equal(42, data[0], "the broadcast from the root " + root);
        }

        Check.done();
        MPI.Finalize();
    }
}
