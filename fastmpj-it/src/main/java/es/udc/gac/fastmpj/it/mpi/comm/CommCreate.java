package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Group;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Comm_create} (MPI-1.1 5.4.2): a new communicator for the processes of a group that is a subset of the group
 * of the communicator, ranked in the order of the group (so it can reorder a communicator that keeps all the processes),
 * and {@code MPI_COMM_NULL} for the processes that are not in the group; every process of the communicator makes the call,
 * and a group that is not a subset is an error. The new communicators are also used to make others.
 */
@MpiProgram(np = {1, 4, 6})
public class CommCreate
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        Group world = MPI.COMM_WORLD.Group();

        int[][] subsets = {
                Members.all(n),
                Members.reversed(Members.all(n)),
                Members.range(0, n - 1, 2),
                Members.all(n / 2),
                Members.range(n - 1, n / 2, -1),
                {n - 1},
                {0}};

        for(int[] members : subsets)
        {
            Intracomm comm = MPI.COMM_WORLD.Create(world.Incl(members));

            Comms.check("Create of " + java.util.Arrays.toString(members), comm, members);
        }

        Comms.check("Create of the empty group", MPI.COMM_WORLD.Create(MPI.GROUP_EMPTY));

        // A communicator made from a communicator that is not COMM_WORLD, where a rank in the group is not a rank in the world
        int[] evens = Members.range(0, n - 1, 2);
        Intracomm even = MPI.COMM_WORLD.Create(world.Incl(evens));

        if(Members.indexOf(evens, MPI.COMM_WORLD.Rank()) != MPI.UNDEFINED)
        {
            Group inEven = even.Group();
            int s = evens.length;

            int[][] positions = {Members.reversed(Members.all(s)), {s - 1}, Members.range(s - 1, 0, -1)};

            for(int[] chosen : positions)
                Comms.check("Create from the even ranks, positions " + java.util.Arrays.toString(chosen), even.Create(inEven.Incl(chosen)), Members.pick(evens, chosen));

            Comms.check("Create from the even ranks of the empty group", even.Create(MPI.GROUP_EMPTY));

            if(n > 1)
                Members.rejects("Create of a group that is not a subset", () -> even.Create(world));
        }

        // Every process calls Create on the communicator that it is in, with the groups that it is in: two disjoint halves, one after the other
        if(n > 1)
        {
            int[] low = Members.all(n / 2), high = Members.range(n / 2, n - 1, 1);
            Intracomm first = MPI.COMM_WORLD.Create(world.Incl(low));
            Intracomm second = MPI.COMM_WORLD.Create(world.Incl(high));

            Comms.check("the low half", first, low);
            Comms.check("the high half", second, high);
        }

        Check.done();
        MPI.Finalize();
    }
}
