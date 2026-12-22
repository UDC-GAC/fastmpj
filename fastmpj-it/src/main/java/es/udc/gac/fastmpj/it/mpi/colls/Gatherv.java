package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Gather with a count per process (MPI-1.1 4.5, {@code MPI_GATHERV}): the root receives the block of each process (a
 * different size, some empty) at the displacement that it gives, relative to its receive offset, with gaps between the
 * blocks and also in the reverse order of the ranks; what is not covered by a block does not change. Every basic
 * type and every rank as root.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "gatherv", values = {30, 31, 32, 33}, np = {3, 4, 8}))
public class Gatherv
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
                        Object mine = Values.make(type, counts[rank] + 6, 100 * rank + t);
                        Object received = Values.blank(type, length);

                        MPI.COMM_WORLD.Gatherv(mine, 4, counts[rank], type, received, 3, counts, displs, type, root);

                        if(rank == root)
                        {
                            Object expected = Values.blank(type, length);

                            for(int source = 0; source < size; source++)
                                System.arraycopy(Values.make(type, counts[source] + 6, 100 * source + t), 4, expected, 3 + displs[source], counts[source]);

                            Values.equal(type, expected, 0, received, 0, length, what + ": the buffer of the root");
                        }
                    }
        }

        Check.done();
        MPI.Finalize();
    }
}
