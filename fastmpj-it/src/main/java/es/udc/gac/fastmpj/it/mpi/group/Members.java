package es.udc.gac.fastmpj.it.mpi.group;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import mpi.Group;
import mpi.MPI;
import mpi.MPIException;

/**
 * What the group programs compare a group with: the members as a list of ranks in {@code COMM_WORLD}, in the order of
 * the group. The model of each operation is computed on those lists, and a group is read back through
 * {@code Translate_ranks} to the group of {@code COMM_WORLD}, where the rank in the group is the rank in the world.
 */
public final class Members
{
    private Members()
    {}

    public static Group world() throws MPIException
    {
        return MPI.COMM_WORLD.Group();
    }

    /** The members of {@code group}, in the order of the group. */
    public static int[] of(Group group) throws MPIException
    {
        int size = group.Size();
        int[] own = new int[size];

        for(int i = 0; i < size; i++)
            own[i] = i;

        return Group.Translate_ranks(group, own, world());
    }

    /** Checks the size, the rank of this process and the members of {@code group} against what is expected. */
    public static void check(String what, Group group, int... expected) throws MPIException
    {
        int me = MPI.COMM_WORLD.Rank();

        Check.equal(expected.length, group.Size(), what + ": Size");
        Check.equal(indexOf(expected, me), group.Rank(), what + ": Rank");
        Check.equal(expected, of(group), what + ": members");

        if(expected.length == 0)
            Check.equal(MPI.IDENT, Group.Compare(group, MPI.GROUP_EMPTY), what + ": an empty group is MPI.GROUP_EMPTY");
    }

    /** The position of {@code rank} in {@code members}, or {@code MPI.UNDEFINED}. */
    public static int indexOf(int[] members, int rank)
    {
        for(int i = 0; i < members.length; i++)
            if(members[i] == rank)
                return i;

        return MPI.UNDEFINED;
    }

    public static int[] union(int[] a, int[] b)
    {
        List<Integer> out = new ArrayList<>();

        for(int rank : a)
            out.add(rank);

        for(int rank : b)
            if(indexOf(a, rank) == MPI.UNDEFINED)
                out.add(rank);

        return array(out);
    }

    public static int[] intersection(int[] a, int[] b)
    {
        List<Integer> out = new ArrayList<>();

        for(int rank : a)
            if(indexOf(b, rank) != MPI.UNDEFINED)
                out.add(rank);

        return array(out);
    }

    public static int[] difference(int[] a, int[] b)
    {
        List<Integer> out = new ArrayList<>();

        for(int rank : a)
            if(indexOf(b, rank) == MPI.UNDEFINED)
                out.add(rank);

        return array(out);
    }

    /** The members at the positions {@code positions}, in that order. */
    public static int[] pick(int[] members, int... positions)
    {
        int[] out = new int[positions.length];

        for(int i = 0; i < out.length; i++)
            out[i] = members[positions[i]];

        return out;
    }

    /** The members but those at {@code positions}. */
    public static int[] drop(int[] members, int... positions)
    {
        List<Integer> out = new ArrayList<>();

        for(int i = 0; i < members.length; i++)
        {
            boolean dropped = false;

            for(int position : positions)
                dropped |= position == i;

            if(!dropped)
                out.add(members[i]);
        }

        return array(out);
    }

    /** {@code from, from + step, ...} while it does not go past {@code to}. */
    public static int[] range(int from, int to, int step)
    {
        List<Integer> out = new ArrayList<>();

        for(int i = from; step > 0 ? i <= to : i >= to; i += step)
            out.add(i);

        return array(out);
    }

    /** {@code 0 .. n - 1}. */
    public static int[] all(int n)
    {
        return range(0, n - 1, 1);
    }

    public static int[] reversed(int[] members)
    {
        int[] out = new int[members.length];

        for(int i = 0; i < out.length; i++)
            out[i] = members[members.length - 1 - i];

        return out;
    }

    private static int[] array(List<Integer> list)
    {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Checks that {@code action} throws an {@code MPIException}. */
    public static void rejects(String what, Action action) throws MPIException
    {
        try
        {
            action.run();
        }
        catch(MPIException e)
        {
            return;
        }

        Check.fail(what + ": no MPIException");
    }

    public interface Action
    {
        void run() throws MPIException;
    }
}
