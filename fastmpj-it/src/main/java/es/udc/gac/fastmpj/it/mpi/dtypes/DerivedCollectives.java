package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.Intracomm;
import mpi.MPI;

/**
 * The data movement collectives with a contiguous type (MPI-1.3 4.2 and 3.12.5, mpiJava 1.2 4.5): the counts are in items, a block is taken
 * at the offset of the buffer, which is an index of the array, and the displacements of the {@code v} versions are in units of the extent of the type, which
 * for a type of 3 elements is 3 indexes of the array. The root that is not the process 0 and the offsets that are not 0 are used on purpose, and
 * so are blocks that are empty or that leave gaps.
 */
@MpiProgram(np = {1, 4, 6})
public class DerivedCollectives
{
    /** Elements of the type, which is the extent as well. */
    private static final int K = 3;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
        {
            Datatype type = Datatype.Contiguous(K, base);

            type.Commit();
            run(base, type);
        }

        Check.done();
        MPI.Finalize();
    }

    private static void run(Datatype base, Datatype type) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        int root = n - 1;
        String t = " of " + Values.name(base);

        // Bcast: 2 items from the offset 1
        Object buf = me == root ? Values.make(base, 8, 11) : Values.blank(base, 8);

        comm.Bcast(buf, 1, 2, type, root);
        Values.equal(base, Values.make(base, 8, 11), 1, buf, 1, 2 * K, "Bcast" + t);

        // Gather and Allgather: 2 items from each process, taken from the offset 1 and put at the offset 2
        Object mine = Values.make(base, 8, 20 + me);
        Object gathered = Values.blank(base, 2 + n * 2 * K + 1);

        comm.Gather(mine, 1, 2, type, gathered, 2, 2, type, root);

        if(me == root)
            for(int r = 0; r < n; r++)
                Values.equal(base, Values.make(base, 8, 20 + r), 1, gathered, 2 + r * 2 * K, 2 * K, "Gather" + t + ", the block of " + r);

        Object all = Values.blank(base, 2 + n * 2 * K + 1);

        comm.Allgather(mine, 1, 2, type, all, 2, 2, type);

        for(int r = 0; r < n; r++)
            Values.equal(base, Values.make(base, 8, 20 + r), 1, all, 2 + r * 2 * K, 2 * K, "Allgather" + t + ", the block of " + r);

        // Scatter: block r of the root goes to the process r
        Object blocks = Values.make(base, 1 + n * 2 * K + 1, 30);
        Object scattered = Values.blank(base, 8);

        comm.Scatter(blocks, 1, 2, type, scattered, 1, 2, type, root);
        Values.equal(base, blocks, 1 + me * 2 * K, scattered, 1, 2 * K, "Scatter" + t);

        // Alltoall: the block j of the process r is the block r of the process j
        Object out = Values.make(base, 1 + n * 2 * K + 1, 40 + me);
        Object in = Values.blank(base, 2 + n * 2 * K + 1);

        comm.Alltoall(out, 1, 2, type, in, 2, 2, type);

        for(int r = 0; r < n; r++)
            Values.equal(base, Values.make(base, 1 + n * 2 * K + 1, 40 + r), 1 + me * 2 * K, in, 2 + r * 2 * K, 2 * K, "Alltoall" + t + ", the block of " + r);

        vectors(base, type, root);
    }

    /** Blocks of 1 to 3 items, some of them empty, with a gap of one item between them (the displacement is in items). */
    private static void vectors(Datatype base, Datatype type, int root) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        String t = " of " + Values.name(base);

        int[] counts = new int[n];

        for(int r = 0; r < n; r++)
            counts[r] = (r + 1) % 4;

        int[] displs = displacements(counts);
        int items = span(counts, displs);

        // Gatherv and Allgatherv: the block of a process goes to its displacement
        Object mine = Values.make(base, 1 + counts[me] * K + 1, 50 + me);
        Object gathered = Values.blank(base, 2 + items * K + 1);

        comm.Gatherv(mine, 1, counts[me], type, gathered, 2, counts, displs, type, root);

        if(me == root)
            for(int r = 0; r < n; r++)
                Values.equal(base, Values.make(base, 1 + counts[r] * K + 1, 50 + r), 1, gathered, 2 + displs[r] * K, counts[r] * K, "Gatherv" + t + ", the block of " + r);

        Object all = Values.blank(base, 2 + items * K + 1);

        comm.Allgatherv(mine, 1, counts[me], type, all, 2, counts, displs, type);

        for(int r = 0; r < n; r++)
            Values.equal(base, Values.make(base, 1 + counts[r] * K + 1, 50 + r), 1, all, 2 + displs[r] * K, counts[r] * K, "Allgatherv" + t + ", the block of " + r);

        // Scatterv: the block r of the root, at its displacement, goes to the process r
        Object blocks = Values.make(base, 1 + items * K + 1, 60);
        Object scattered = Values.blank(base, 1 + counts[me] * K + 1);

        comm.Scatterv(blocks, 1, counts, displs, type, scattered, 1, counts[me], type, root);
        Values.equal(base, blocks, 1 + displs[me] * K, scattered, 1, counts[me] * K, "Scatterv" + t);

        // Alltoallv: the process r sends 1 to 3 items to the process j, and what it sends is what j receives from r
        int[] sendCounts = new int[n], recvCounts = new int[n];

        for(int j = 0; j < n; j++)
        {
            sendCounts[j] = 1 + (me + j) % 3;
            recvCounts[j] = 1 + (j + me) % 3;
        }

        int[] sendDispls = displacements(sendCounts), recvDispls = displacements(recvCounts);
        Object out = Values.make(base, 1 + span(sendCounts, sendDispls) * K + 1, 70 + me);
        Object in = Values.blank(base, 2 + span(recvCounts, recvDispls) * K + 1);

        comm.Alltoallv(out, 1, sendCounts, sendDispls, type, in, 2, recvCounts, recvDispls, type);

        for(int r = 0; r < n; r++)
        {
            int[] theirCounts = new int[n];

            for(int j = 0; j < n; j++)
                theirCounts[j] = 1 + (r + j) % 3;

            int[] theirDispls = displacements(theirCounts);

            Values.equal(base, Values.make(base, 1 + span(theirCounts, theirDispls) * K + 1, 70 + r), 1 + theirDispls[me] * K, in, 2 + recvDispls[r] * K, recvCounts[r] * K,
                    "Alltoallv" + t + ", the block of " + r);
        }
    }

    /** Where each block starts, in items, with a gap of one item after each one. */
    private static int[] displacements(int[] counts)
    {
        int[] displs = new int[counts.length];
        int at = 0;

        for(int i = 0; i < counts.length; i++)
        {
            displs[i] = at;
            at += counts[i] + 1;
        }

        return displs;
    }

    private static int span(int[] counts, int[] displs)
    {
        int span = 0;

        for(int i = 0; i < counts.length; i++)
            span = Math.max(span, displs[i] + counts[i]);

        return span;
    }
}
