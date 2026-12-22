package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Operations defined by the user (MPI-1.1 4.9.4, {@code MPI_OP_CREATE}) in {@code Reduce}, {@code Allreduce}, {@code Scan} and
 * {@code Reduce_scatter}: a commutative one (a sum) and one that is not commutative, the product of 2 x 2 matrices,
 * for which the result is right only if the contributions are combined in the order of the ranks, whatever
 * the algorithm that the library uses.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60,
        algorithms = {@MpiProgram.Algorithms(operation = "reduce", values = {90, 91, 92}, np = {3, 4, 8}), @MpiProgram.Algorithms(operation = "allreduce", values = {100, 101, 102, 103, 104}, np = {3, 4, 8}),
                @MpiProgram.Algorithms(operation = "reducescatter", values = {110, 111, 112, 113, 114}, np = {3, 4, 8}), @MpiProgram.Algorithms(operation = "scan", values = {120, 121}, np = {3, 4, 8})})
public class UserOps
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(boolean matrices : new boolean[] {false, true})
            for(int m : new int[] {1, 3, 500})
            {
                // m items of 4 longs: for the sum they are only 4 m numbers; a matrix is 4 of them
                int n = 4 * m;
                String kind = matrices ? "matrix product" : "sum";
                mpi.Op op = matrices ? Reductions.USER_MATRIX : Reductions.USER_SUM;
                long[] mine = matrices ? Reductions.matrices(m, rank, n) : Reductions.sums(n, rank, n);
                long[] sendBuffer = new long[n + 5];

                System.arraycopy(mine, 0, sendBuffer, 2, n);

                for(int root = 0; root < size; root++)
                {
                    long[] result = new long[n + 7];

                    MPI.COMM_WORLD.Reduce(sendBuffer, 2, result, 3, n, MPI.LONG, op, root);

                    if(rank == root)
                        Reductions.check(matrices ? Reductions.matrixFold(m, 0, size - 1, n) : Reductions.sumFold(n, 0, size - 1, n), result, 3, 3, 4, kind + ", Reduce, root " + root);
                }

                long[] all = new long[n + 7];

                MPI.COMM_WORLD.Allreduce(sendBuffer, 2, all, 3, n, MPI.LONG, op);
                Reductions.check(matrices ? Reductions.matrixFold(m, 0, size - 1, n) : Reductions.sumFold(n, 0, size - 1, n), all, 3, 3, 4, kind + ", Allreduce");

                long[] prefix = new long[n + 7];

                MPI.COMM_WORLD.Scan(sendBuffer, 2, prefix, 3, n, MPI.LONG, op);
                Reductions.check(matrices ? Reductions.matrixFold(m, 0, rank, n) : Reductions.sumFold(n, 0, rank, n), prefix, 3, 3, 4, kind + ", Scan");

                // Reduce_scatter: the vector of 4 m items is split in blocks of 4 (one matrix) or of 1 (a number) per process, some empty
                int[] counts = new int[size];
                int total = 0, before = 0;

                for(int i = 0; i < size; i++)
                {
                    counts[i] = (matrices ? 4 : 1) * (i % 3 == 1 ? 0 : i + 1);
                    total += counts[i];

                    if(i < rank)
                        before += counts[i];
                }

                long[] vector = matrices ? Reductions.matrices(total / 4, rank, total) : Reductions.sums(total, rank, total);
                long[] scatterSend = new long[total + 5];

                System.arraycopy(vector, 0, scatterSend, 2, total);

                long[] block = new long[counts[rank] + 7];
                long[] whole = matrices ? Reductions.matrixFold(total / 4, 0, size - 1, total) : Reductions.sumFold(total, 0, size - 1, total);
                long[] expected = new long[counts[rank]];

                System.arraycopy(whole, before, expected, 0, counts[rank]);
                MPI.COMM_WORLD.Reduce_scatter(scatterSend, 2, block, 3, counts, MPI.LONG, op);
                Reductions.check(expected, block, 3, 3, 4, kind + ", Reduce_scatter");
            }

        Check.done();
        MPI.Finalize();
    }
}
