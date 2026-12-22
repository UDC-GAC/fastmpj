package es.udc.gac.fastmpj.it.mpi.comm;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;

/**
 * What the communicator programs check a communicator against: the members as a list of ranks in {@code COMM_WORLD}, in the
 * order of the communicator. A process that is a member has to find the size, its rank, its group and a communication that
 * work like that, and one that is not has to find {@code MPI.COMM_NULL}.
 */
public final class Comms
{
    private Comms()
    {}

    /** Checks {@code comm} against {@code expected}: the ranks of {@code COMM_WORLD} of its members, in the order of the communicator. */
    public static void check(String what, Comm comm, int... expected) throws MPIException
    {
        int me = MPI.COMM_WORLD.Rank();
        int index = Members.indexOf(expected, me);

        if(index == MPI.UNDEFINED)
        {
            Check.that(comm.Is_null(), what + ": a process that is not a member has to get MPI.COMM_NULL");
            return;
        }

        Check.that(!comm.Is_null(), what + ": a member got MPI.COMM_NULL");
        Check.that(!comm.Test_inter(), what + ": Test_inter is true");
        Check.equal(expected.length, comm.Size(), what + ": Size");
        Check.equal(index, comm.Rank(), what + ": Rank");
        Check.equal(expected, Members.of(comm.Group()), what + ": members of the group");

        // The communicator has to work, in the order that it says: gather, reduce and a ring of messages
        // (mpiJava types MPI.COMM_SELF as a Comm; every communicator that is checked here is an intra-communicator, the only kind that has collective operations)
        Intracomm intra = (Intracomm) comm;
        int[] mine = {me};
        int[] gathered = new int[expected.length];

        intra.Allgather(mine, 0, 1, MPI.INT, gathered, 0, 1, MPI.INT);
        Check.equal(expected, gathered, what + ": Allgather of the ranks of the world");

        int[] sum = new int[1];

        intra.Allreduce(mine, 0, sum, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(java.util.Arrays.stream(expected).sum(), sum[0], what + ": Allreduce of the ranks of the world");

        int size = expected.length;
        int[] before = new int[1];

        comm.Sendrecv(mine, 0, 1, MPI.INT, (index + 1) % size, 77, before, 0, 1, MPI.INT, (index + size - 1) % size, 77);
        Check.equal(expected[(index + size - 1) % size], before[0], what + ": ring of messages");
    }

    /**
     * What {@code Split} has to make of a color and a key for each process of a communicator: the world ranks of the
     * process {@code me} of a group of processes {@code members} (in the order of that communicator), or {@code null} if its
     * color is {@code MPI.UNDEFINED}. The processes of a color go by key and, for equal keys, by rank in the communicator.
     */
    public static int[] splitModel(int[] members, int[] colors, int[] keys, int me)
    {
        if(colors[me] == MPI.UNDEFINED)
            return null;

        List<Integer> positions = new ArrayList<>();

        for(int i = 0; i < members.length; i++)
            if(colors[i] == colors[me])
                positions.add(i);

        // Stable by construction: the positions are in the order of the old ranks and the sort is stable
        positions.sort((a, b) -> Integer.compare(keys[a], keys[b]));

        int[] out = new int[positions.size()];

        for(int i = 0; i < out.length; i++)
            out[i] = members[positions.get(i)];

        return out;
    }
}
