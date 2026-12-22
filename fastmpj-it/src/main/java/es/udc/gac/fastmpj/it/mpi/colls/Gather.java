package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Gather (MPI-1.1 4.5, {@code MPI_GATHER}): the root receives the {@code count} elements that every process sends (from its send
 * offset), one block after the other in the order of the ranks, starting at its receive offset; the rest of its buffer
 * does not change. Every basic type, every rank as root, counts from empty to large ones.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "gather", values = {10, 11, 12, 13}, np = {3, 4, 8}))
public class Gather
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
                    Object mine = Values.make(type, count + 8, 100 * rank + t);
                    Object received = Values.blank(type, size * count + 11);

                    MPI.COMM_WORLD.Gather(mine, 2, count, type, received, 5, count, type, root);

                    if(rank == root)
                    {
                        Object expected = Values.blank(type, size * count + 11);

                        for(int source = 0; source < size; source++)
                            System.arraycopy(Values.make(type, count + 8, 100 * source + t), 2, expected, 5 + source * count, count);

                        Values.equal(type, expected, 0, received, 0, size * count + 11, what + ": the buffer of the root");
                    }
                }
        }

        Check.done();
        MPI.Finalize();
    }
}
