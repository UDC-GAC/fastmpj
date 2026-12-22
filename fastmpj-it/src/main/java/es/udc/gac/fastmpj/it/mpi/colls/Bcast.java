package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Broadcast (MPI-1.1 4.4, {@code MPI_BCAST}): the {@code count} elements of the root that start at {@code offset} arrive to
 * the same place of the buffer of every process and nothing else of those buffers changes, for every basic type, every
 * rank as root and counts from empty to messages with the size of the large ones of the protocols (small and
 * large messages choose other algorithms).
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "bcast", values = {1, 2, 3, 4, 5}, np = {3, 4, 8}))
public class Bcast
{
    private static final int[] COUNTS = {0, 1, 17, 3000, 70000}, OBJECT_COUNTS = {0, 1, 17, 300};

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
                    int seed = 100 * root + t;
                    Object expected = Values.make(type, count + 10, seed);
                    Object buffer = rank == root ? Values.make(type, count + 10, seed) : Values.blank(type, count + 10);
                    String what = Values.name(type) + ", " + count + " elements, root " + root;

                    MPI.COMM_WORLD.Bcast(buffer, 3, count, type, root);

                    Values.equal(type, expected, 3, buffer, 3, count, what + ": the elements that were broadcast");

                    if(rank == root)
                        Values.equal(type, expected, 0, buffer, 0, count + 10, what + ": the buffer of the root");
                    else
                    {
                        Values.equal(type, Values.blank(type, 3), 0, buffer, 0, 3, what + ": before the offset");
                        Values.equal(type, Values.blank(type, 7), 0, buffer, 3 + count, 7, what + ": after the elements");
                    }
                }
        }

        Check.done();
        MPI.Finalize();
    }
}
