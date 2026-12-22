package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Timers (MPI-1.1 7.4, {@code MPI_WTIME}, {@code MPI_WTICK}): {@code Wtime} is a time in seconds that does not go back and
 * that follows real time (a pause of 100 ms is measured as about 100 ms, so it is not in other units or in whole
 * seconds), and {@code Wtick}, the resolution, is positive and not greater than one second.
 */
@MpiProgram(np = {1, 2})
public class WtimeWtick
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        double previous = MPI.Wtime();

        for(int i = 0; i < 100000; i++)
        {
            double now = MPI.Wtime();

            Check.that(now >= previous, "MPI.Wtime went back from " + previous + " to " + now);
            previous = now;
        }

        double start = MPI.Wtime();

        Thread.sleep(100);

        double elapsed = MPI.Wtime() - start;

        Check.that(elapsed >= 0.09 && elapsed < 2.0, "a pause of 100 ms was measured as " + elapsed + " s");

        double tick = MPI.Wtick();

        Check.that(tick > 0.0 && tick <= 1.0, "MPI.Wtick() is " + tick + ", it has to be in (0, 1] seconds");

        Check.done();
        MPI.Finalize();
    }
}
