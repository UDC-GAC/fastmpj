package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;

/**
 * Reduce and scatter (MPI-1.1 4.10, {@code MPI_REDUCE_SCATTER}): the vectors of all the processes (as long as the sum of the
 * counts) are combined item by item and the result is split in blocks of the sizes that the counts say (some
 * empty): the process of rank i receives the block number i at its receive offset, with each predefined operation
 * and the types that it accepts; nothing else of its buffer changes. Blocks that are too large for the eager protocol of the devices are
 * combined too: a send of one of them waits for its receive.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "reducescatter", values = {110, 111, 112, 113, 114}, np = {3, 4, 8}))
public class ReduceScatter
{
    private static final int[] UNITS = {1, 40};

    /* Above the default protocol switch of the devices, 65536 bytes */
    private static final int LARGE = 20000;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(Reductions.Predefined predefined : Reductions.PREDEFINED)
            for(Datatype type : predefined.types)
                for(int unit : UNITS)
                {
                    int[] counts = Layouts.counts(size, unit, 3);
                    int total = 0, before = 0;

                    for(int i = 0; i < size; i++)
                    {
                        total += counts[i];

                        if(i < rank)
                            before += counts[i];
                    }

                    String what = predefined + " of " + total + " " + Reductions.name(type) + " in blocks of " + unit + " times the rank + 1";
                    Object mine = Reductions.padded(Reductions.contribution(predefined.kind, type, total, rank, total), 2, 3);
                    Object result = Reductions.padded(Reductions.blank(type, counts[rank]), 3, 4);
                    Object whole = Reductions.fold(predefined.kind, type, total, 0, size - 1, total);
                    int width = Reductions.elements(type, 1);
                    Object expected = java.lang.reflect.Array.newInstance(whole.getClass().getComponentType(), width * counts[rank]);

                    System.arraycopy(whole, width * before, expected, 0, width * counts[rank]);
                    MPI.COMM_WORLD.Reduce_scatter(mine, 2, result, 3, counts, type, predefined.op);
                    Reductions.check(expected, result, 3, 3, 4, what);
                }

        largeBlocks(rank, size);
        Check.done();
        MPI.Finalize();
    }

    /* The same block for every process, so all of them have to wait at the same time */
    private static void largeBlocks(int rank, int size) throws Exception
    {
        int[] counts = new int[size];
        int[] mine = new int[size * LARGE];
        int[] result = new int[LARGE];
        int[] expected = new int[LARGE];

        java.util.Arrays.fill(counts, LARGE);

        for(int i = 0; i < mine.length; i++)
            mine[i] = i * (rank + 1);

        for(int i = 0; i < LARGE; i++)
            expected[i] = (rank * LARGE + i) * (size * (size + 1) / 2);

        MPI.COMM_WORLD.Reduce_scatter(mine, 0, result, 0, counts, MPI.INT, MPI.SUM);
        Reductions.check(expected, result, 0, 0, 0, "Sum of blocks of " + LARGE + " ints");
    }
}
