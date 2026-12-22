package es.udc.gac.fastmpj.it.apps;

import mpi.MPI;

/**
 * Application that is run from a jar: it needs {@link Dep} (in another jar) and a static counter
 * that, when every rank loads the application on its own, is 1 for all of them.
 */
public class JarApp
{
    private static int counter = 0;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        int rank = MPI.COMM_WORLD.Rank();

        // Ranks that share the class would increment the same counter
        Thread.sleep(300L * rank);
        counter++;
        Thread.sleep(500);

        System.out.println("rank " + rank + " counter=" + counter + " " + Dep.message());
        MPI.Finalize();
    }
}
