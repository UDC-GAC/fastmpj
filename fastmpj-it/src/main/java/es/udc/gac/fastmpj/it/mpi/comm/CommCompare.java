package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.Group;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Comm_compare} (MPI-1.1 5.6): {@code IDENT} for the same communicator, {@code CONGRUENT} for the same group in
 * the same order and different contexts, {@code SIMILAR} for the same members in another order, {@code UNEQUAL} otherwise.
 */
@MpiProgram(np = {1, 4, 6})
public class CommCompare
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();
        Group world = MPI.COMM_WORLD.Group();

        Check.equal(MPI.IDENT, Comm.Compare(MPI.COMM_WORLD, MPI.COMM_WORLD), "COMM_WORLD with itself");
        Check.equal(MPI.IDENT, Comm.Compare(MPI.COMM_SELF, MPI.COMM_SELF), "COMM_SELF with itself");

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();

        Check.equal(MPI.CONGRUENT, Comm.Compare(MPI.COMM_WORLD, dup), "COMM_WORLD with a duplicate");
        Check.equal(MPI.CONGRUENT, Comm.Compare(dup, MPI.COMM_WORLD), "a duplicate with COMM_WORLD");
        Check.equal(MPI.IDENT, Comm.Compare(dup, dup), "a duplicate with itself");

        Intracomm sameGroup = MPI.COMM_WORLD.Create(world);

        Check.equal(MPI.CONGRUENT, Comm.Compare(MPI.COMM_WORLD, sameGroup), "COMM_WORLD with a communicator made with its group");

        // COMM_SELF has the group of one process: it is the same as COMM_WORLD only if that has one
        Check.equal(n == 1 ? MPI.CONGRUENT : MPI.UNEQUAL, Comm.Compare(MPI.COMM_WORLD, MPI.COMM_SELF), "COMM_WORLD with COMM_SELF");

        if(n > 1)
        {
            Intracomm reversed = MPI.COMM_WORLD.Create(world.Incl(Members.reversed(Members.all(n))));

            Check.equal(MPI.SIMILAR, Comm.Compare(MPI.COMM_WORLD, reversed), "COMM_WORLD with the same processes in another order");
            Check.equal(MPI.SIMILAR, Comm.Compare(reversed, MPI.COMM_WORLD), "the same processes in another order with COMM_WORLD");

            Intracomm first = MPI.COMM_WORLD.Create(world.Incl(Members.all(n - 1)));
            Intracomm firstAgain = MPI.COMM_WORLD.Create(world.Incl(Members.all(n - 1)));
            Intracomm firstBackwards = MPI.COMM_WORLD.Create(world.Incl(Members.reversed(Members.all(n - 1))));

            if(me < n - 1)
            {
                Check.equal(MPI.UNEQUAL, Comm.Compare(MPI.COMM_WORLD, first), "COMM_WORLD with a communicator of fewer processes");
                Check.equal(MPI.UNEQUAL, Comm.Compare(first, MPI.COMM_WORLD), "a communicator of fewer processes with COMM_WORLD");
                Check.equal(MPI.CONGRUENT, Comm.Compare(first, firstAgain), "two communicators made with the same group");
                Check.equal(MPI.SIMILAR, Comm.Compare(first, firstBackwards), "two communicators with the same processes in another order");
                Check.equal(MPI.UNEQUAL, Comm.Compare(first, MPI.COMM_SELF), "a communicator with COMM_SELF");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
