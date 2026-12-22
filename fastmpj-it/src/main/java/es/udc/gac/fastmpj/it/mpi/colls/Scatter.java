package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Scatter (MPI-1.1 4.6, {@code MPI_SCATTER}): the root splits its send buffer (from its send offset) in blocks of {@code count}
 * elements and gives the block number i to the process of rank i, which receives it at its receive offset, and nothing
 * else of its buffer changes. Every basic type, every rank as root, counts from empty to large ones.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "scatter", values = {20, 21}, np = {3, 4, 8}))
public class Scatter
{
    private static final int[] COUNTS = {0, 1, 17, 1500, 40000}, OBJECT_COUNTS = {0, 1, 17, 200};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            Datatype type = Values.TYPES[t];

            for(int count : type == MPI.OBJECT ? OBJECT_COUNTS : COUNTS)
                for(int root = 0; root < size; root++)
                {
                    String what = Values.name(type) + ", " + count + " elements per process, root " + root;
                    Object whole = Values.make(type, size * count + 7, 100 * root + t);
                    Object received = Values.blank(type, count + 9);

                    MPI.COMM_WORLD.Scatter(rank == root ? whole : Values.blank(type, size * count + 7), 3, count, type, received, 4, count, type, root);

                    Object expected = Values.blank(type, count + 9);

                    System.arraycopy(whole, 3 + rank * count, expected, 4, count);
                    Values.equal(type, expected, 0, received, 0, count + 9, what + ": the buffer of the process");
                }
        }

        Check.done();
        MPI.Finalize();
    }
}
