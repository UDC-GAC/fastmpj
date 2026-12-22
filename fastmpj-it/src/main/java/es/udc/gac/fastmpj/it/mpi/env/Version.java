package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Version number (MPI-1.3 7.1.1, {@code MPI_GET_VERSION}): the library says which version of MPI it implements as two integers,
 * version and subversion. MPI-1.3 only corrects and clarifies MPI-1.2, so it keeps {@code MPI_VERSION} 1 and {@code MPI_SUBVERSION} 2: that is the answer.
 * Every process gets the same one.
 */
@MpiProgram(np = {1, 2})
public class Version
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int[] version = MPI.Get_version();

        Check.equal(2L, version.length, "length of the array returned by MPI.Get_version()");
        Check.equal(1L, version[0], "MPI version");
        Check.equal(2L, version[1], "MPI subversion (MPI-1.3 7.1.1 keeps it at 2)");

        // Every process of the job runs the same library
        int[] mine = {version[0], version[1]};
        int[] min = new int[2], max = new int[2];

        MPI.COMM_WORLD.Allreduce(mine, 0, min, 0, 2, MPI.INT, MPI.MIN);
        MPI.COMM_WORLD.Allreduce(mine, 0, max, 0, 2, MPI.INT, MPI.MAX);
        Check.equal(min, max, "version and subversion are the same in every process");

        Check.done();
        MPI.Finalize();
    }
}
