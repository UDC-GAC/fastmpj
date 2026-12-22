package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Scatter with a count per process (MPI-1.1 4.6, {@code MPI_SCATTERV}): the root gives each process the block that starts at
 * its displacement (relative to the send offset) and has its count (different sizes, some empty), with gaps between
 * the blocks and also in the reverse order of the ranks, and the process receives it at its receive offset without
 * changing anything else. Every basic type and every rank as root.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "scatterv", values = {40, 41}, np = {3, 4, 8}))
public class Scatterv
{
    private static final int[] UNITS = {1, 5, 400, 6000}, OBJECT_UNITS = {1, 5, 30};
    /** Gap between blocks and whether they are in the reverse order: contiguous (the usual case, with its offset), with gaps, and with gaps in reverse. */
    private static final int[][] LAYOUTS = {{0, 0}, {2, 0}, {2, 1}};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            Datatype type = Values.TYPES[t];

            for(int unit : type == MPI.OBJECT ? OBJECT_UNITS : UNITS)
                for(int[] layout : LAYOUTS)
                    for(int root = 0; root < size; root++)
                    {
                        int[] counts = Layouts.counts(size, unit, 3);
                        boolean reversed = layout[1] == 1;
                        int[] displs = Layouts.displs(counts, layout[0], reversed);
                        int length = Layouts.span(counts, displs) + 9;
                        String what = Values.name(type) + ", " + unit + " per rank, " + (layout[0] == 0 ? "contiguous" : reversed ? "gaps, reversed" : "gaps") + ", root " + root;
                        Object whole = Values.make(type, length, 100 * root + t);
                        Object received = Values.blank(type, counts[rank] + 7);

                        MPI.COMM_WORLD.Scatterv(rank == root ? whole : Values.blank(type, length), 3, counts, displs, type, received, 4, counts[rank], type, root);

                        Object expected = Values.blank(type, counts[rank] + 7);

                        System.arraycopy(whole, 3 + displs[rank], expected, 4, counts[rank]);
                        Values.equal(type, expected, 0, received, 0, counts[rank] + 7, what + ": the buffer of the process");
                    }
        }

        Check.done();
        MPI.Finalize();
    }
}
