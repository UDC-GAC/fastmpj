package es.udc.gac.fastmpj.it.mpi.comm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.Group;
import mpi.Intercomm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Inter-communicators (MPI-1.1 5.6): {@code MPI_Intercomm_create} makes one from two disjoint intra-communicators and a
 * peer communicator that only the two leaders have to use (they are named by the rank in their own communicator and the
 * rank of the other in the peer communicator); the size, rank and group are those of the local group, the remote group
 * is the other one, a message is addressed to a rank of the remote group and its status says the rank in the remote
 * group, and {@code MPI_Intercomm_merge} makes an intra-communicator with the low group first. It is made with groups of
 * different sizes, with a peer communicator that is {@code COMM_WORLD}, one with the ranks in another order and
 * one that has only the leaders, with the leader being the first or the last of its group, and with processes that
 * are in neither group.
 */
@MpiProgram(np = {4, 6})
public class IntercommCreate
{
    private static final int WORLD = 0, REVERSED = 1, LEADERS = 2;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        int[] sizes = {n / 2, 1, n - 2};

        for(int kind : new int[] {WORLD, REVERSED, LEADERS})
            for(boolean leaderLast : new boolean[] {false, true})
                for(int k : sizes)
                {
                    int[] a = Members.all(k);
                    int[] b = Members.range(k, n - 1, 1);

                    run(kind, leaderLast, a, b);
                }

        // Processes that are in neither group
        int[] a = Members.all((n - 1) / 2);

        run(WORLD, false, a, Members.range(a.length, n - 2, 1));
        run(LEADERS, true, a, Members.range(a.length, n - 2, 1));

        Check.done();
        MPI.Finalize();
    }

    private static void run(int kind, boolean leaderLast, int[] a, int[] b) throws Exception
    {
        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();
        Group world = MPI.COMM_WORLD.Group();
        String what = "peer " + new String[] {"COMM_WORLD", "COMM_WORLD reversed", "of the leaders"}[kind] + ", leaders " + (leaderLast ? "last" : "first") + ", groups "
                + Arrays.toString(a) + " and " + Arrays.toString(b);

        Intracomm localA = MPI.COMM_WORLD.Create(world.Incl(a));
        Intracomm localB = MPI.COMM_WORLD.Create(world.Incl(b));

        boolean inA = Members.indexOf(a, me) != MPI.UNDEFINED;
        boolean inB = Members.indexOf(b, me) != MPI.UNDEFINED;

        int[] leaders = {a[leaderLast ? a.length - 1 : 0], b[leaderLast ? b.length - 1 : 0]};

        Intracomm peer;
        int[] peerMembers;

        if(kind == REVERSED)
        {
            peerMembers = Members.reversed(Members.all(n));
            peer = MPI.COMM_WORLD.Create(world.Incl(peerMembers));
        }
        else if(kind == LEADERS)
        {
            peerMembers = leaders;
            peer = MPI.COMM_WORLD.Create(world.Incl(leaders));
        }
        else
        {
            peerMembers = Members.all(n);
            peer = MPI.COMM_WORLD;
        }

        if(!inA && !inB)
            return;

        int[] mine = inA ? a : b, other = inA ? b : a;
        Intracomm local = inA ? localA : localB;
        int localLeader = leaderLast ? mine.length - 1 : 0;
        int remoteLeader = Members.indexOf(peerMembers, leaders[inA ? 1 : 0]);

        Intercomm inter = peer.Create_intercomm(local, localLeader, remoteLeader, 99);

        Check.that(inter.Test_inter(), what + ": Test_inter is false");
        Check.equal(MPI.UNDEFINED, inter.Topo_test(), what + ": an inter-communicator has no topology (MPI-1.3 6.1)");
        Check.equal(mine.length, inter.Size(), what + ": Size");
        Check.equal(Members.indexOf(mine, me), inter.Rank(), what + ": Rank");
        Check.equal(other.length, inter.Remote_size(), what + ": Remote_size");
        Check.equal(mine, Members.of(inter.Group()), what + ": the local group");
        Check.equal(other, Members.of(inter.Remote_group()), what + ": the remote group");
        Check.equal(MPI.IDENT, Comm.Compare(inter, inter), what + ": Compare with itself");

        exchange(what, inter, mine, other, inA ? 0 : 1);
        merge(what, inter, a, b, inA);

        Comm copy = inter.clone();

        Check.that(copy.Test_inter(), what + ": a duplicate is not an inter-communicator");
        Check.equal(MPI.CONGRUENT, Comm.Compare(inter, copy), what + ": Compare with a duplicate");
        exchange(what + " (a duplicate)", (Intercomm) copy, mine, other, inA ? 0 : 1);
    }

    /** The process of rank {@code r} sends to the rank {@code r % remote size} of the other group; each one receives from the ranks that send to it. */
    private static void exchange(String what, Intercomm inter, int[] mine, int[] other, int side) throws Exception
    {
        int rank = inter.Rank();
        int to = rank % other.length;

        int[] senders = remoteRanksFor(rank, mine.length, other.length);
        Request sent = inter.Isend(new int[] {1000 * side + rank}, 0, 1, MPI.INT, to, 5);

        // Each sender by its rank, then the same number of messages from any source
        for(int sender : senders)
        {
            int[] got = new int[1];
            Status status = inter.Recv(got, 0, 1, MPI.INT, sender, 5);

            Check.equal(sender, status.source, what + ": the rank in the remote group that the status of a receive says");
            Check.equal(1000 * (1 - side) + sender, got[0], what + ": the message from the rank " + sender + " of the remote group");
        }

        sent.Wait();

    }

    /** The ranks of the remote group that send to the rank {@code rank} of this one. */
    private static int[] remoteRanksFor(int rank, int mine, int remote)
    {
        List<Integer> list = new ArrayList<>();

        for(int i = 0; i < remote; i++)
            if(i % mine == rank)
                list.add(i);

        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    private static void merge(String what, Intercomm inter, int[] a, int[] b, boolean inA) throws Exception
    {
        // The group of the processes that say high is after the other
        Intracomm lowFirst = inter.Merge(!inA);

        Comms.check(what + ": Merge with A low", lowFirst, concat(a, b));

        Intracomm highFirst = inter.Merge(inA);

        Comms.check(what + ": Merge with A high", highFirst, concat(b, a));
    }

    private static int[] concat(int[] x, int[] y)
    {
        int[] out = Arrays.copyOf(x, x.length + y.length);

        System.arraycopy(y, 0, out, x.length, y.length);

        return out;
    }
}
