package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Comm_free} (MPI-1.1 5.4.3): a communicator that has been freed is {@code MPI_COMM_NULL}, and the others, the one
 * that it was copied from and the copies of it included, go on working.
 */
@MpiProgram(np = {1, 4})
public class CommFree
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int[] everyone = Members.all(n);

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();
        Intracomm other = (Intracomm) MPI.COMM_WORLD.clone();

        Check.that(!dup.Is_null(), "a duplicate is MPI.COMM_NULL before it is freed");

        dup.Free();

        Check.that(dup.Is_null(), "a freed communicator is not MPI.COMM_NULL");
        Comms.check("COMM_WORLD after freeing a duplicate", MPI.COMM_WORLD, everyone);
        Comms.check("a duplicate after freeing another", other, everyone);

        Intracomm copy = (Intracomm) other.clone();

        other.Free();

        Check.that(other.Is_null(), "a freed communicator is not MPI.COMM_NULL");
        Comms.check("a copy after freeing the communicator that it comes from", copy, everyone);

        // Communicators are made and freed again and again
        for(int i = 0; i < 50; i++)
        {
            Intracomm temporary = MPI.COMM_WORLD.Split(MPI.COMM_WORLD.Rank() % 2, 0);

            Comms.check("a communicator that is made and freed " + i, temporary, Members.range(MPI.COMM_WORLD.Rank() % 2, n - 1, 2));
            temporary.Free();
        }

        Check.that(MPI.COMM_NULL.Is_null(), "MPI.COMM_NULL is not MPI.COMM_NULL");

        Check.done();
        MPI.Finalize();
    }
}
