package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Barrier (MPI-1.1 4.3, {@code MPI_BARRIER}): no process leaves it before all of them have entered. Each rank in turn arrives
 * 200 ms late while the others wait in the barrier, and none of them gets out before it (they have been inside for
 * about that time), and the barrier can be used again and again.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "barrier", values = {130, 131, 132, 133}, np = {2, 3, 4, 8}))
public class Barrier
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(int late = 0; late < size; late++)
        {
            MPI.COMM_WORLD.Barrier();

            double start = MPI.Wtime();

            if(rank == late)
                Thread.sleep(200);

            MPI.COMM_WORLD.Barrier();

            double inside = MPI.Wtime() - start;

            if(rank != late)
                Check.that(inside >= 0.15, "rank " + rank + " left the barrier after " + inside + " s, although rank " + late + " arrived 0.2 s late");
        }

        for(int i = 0; i < 200; i++)
            MPI.COMM_WORLD.Barrier();

        Check.done();
        MPI.Finalize();
    }
}
