package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;

/**
 * Reduce (MPI-1.1 4.9, {@code MPI_REDUCE}): the root receives, in its receive buffer from the receive offset, the combination
 * of the contributions of all the processes (from their send offsets) with each predefined operation and the types
 * that it accepts (maximum, minimum, sum, product, logical and bitwise operations, and the position of the maximum
 * and of the minimum, which in a tie is the lowest rank); nothing else of its buffer changes. Every rank as root.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "reduce", values = {90, 91, 92}, np = {3, 4, 8}))
public class Reduce
{
    private static final int[] COUNTS = {1, 17, 3000};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(Reductions.Predefined predefined : Reductions.PREDEFINED)
            for(Datatype type : predefined.types)
                for(int count : COUNTS)
                    for(int root = 0; root < size; root++)
                    {
                        String what = predefined + " of " + count + " " + Reductions.name(type) + ", root " + root;
                        Object mine = Reductions.padded(Reductions.contribution(predefined.kind, type, count, rank, count), 2, 3);
                        Object result = Reductions.padded(Reductions.blank(type, count), 3, 4);

                        MPI.COMM_WORLD.Reduce(mine, 2, result, 3, count, type, predefined.op, root);

                        if(rank == root)
                            Reductions.check(Reductions.fold(predefined.kind, type, count, 0, size - 1, count), result, 3, 3, 4, what);
                    }

        Check.done();
        MPI.Finalize();
    }
}
