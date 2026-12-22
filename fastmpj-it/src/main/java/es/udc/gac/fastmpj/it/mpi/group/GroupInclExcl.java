package es.udc.gac.fastmpj.it.mpi.group;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Group;
import mpi.MPI;

/**
 * Groups made of the members of another one (MPI-1.1 5.3.2): the ranks of {@code MPI_Group_incl} are positions in the
 * group, in the order that gives the order of the new group (so it can reorder a group that it keeps whole);
 * {@code MPI_Group_excl} keeps the order of the group; the triplets (first, last, stride) of
 * {@code MPI_Group_range_incl} and {@code MPI_Group_range_excl} can go down with a negative stride; a call with ranks
 * that are not in the group or that repeat one (the ranks have to be distinct) is an error, and an empty result is {@code MPI_GROUP_EMPTY}. Each operation is checked on
 * groups that are not the group of {@code COMM_WORLD}, where the position of a process is not its rank in the world.
 */
@MpiProgram(np = {1, 4, 6})
public class GroupInclExcl
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        Group world = MPI.COMM_WORLD.Group();

        int[] odds = n > 1 ? Members.range(1, n - 1, 2) : new int[0];
        int[] evens = Members.range(0, n - 1, 2);

        int[][] bases = {Members.all(n), Members.reversed(Members.all(n)), evens, Members.union(odds, evens), Members.reversed(evens)};

        for(int i = 0; i < bases.length; i++)
        {
            Group base = world.Incl(bases[i]);
            String name = "the group " + i + ": ";

            Members.check(name + "Incl on the group of COMM_WORLD", base, bases[i]);

            incl(name, base, bases[i]);
            excl(name, base, bases[i]);
            ranges(name, base, bases[i]);
            errors(name, base, bases[i].length);
        }

        // A group made from a group made from a group
        if(n > 1)
        {
            Group twice = world.Incl(Members.reversed(Members.all(n))).Excl(new int[] {0}).Incl(Members.all(n - 1)).Range_incl(new int[][] {{n - 2, 0, -1}});

            Members.check("Incl, Excl, Incl and Range_incl in a row", twice, Members.all(n - 1));
        }

        Check.done();
        MPI.Finalize();
    }

    private static void incl(String name, Group base, int[] members) throws Exception
    {
        int s = members.length;

        check(name + "Incl of nothing", base.Incl(new int[0]));
        check(name + "Incl of the first", base.Incl(new int[] {0}), members[0]);
        check(name + "Incl of the last", base.Incl(new int[] {s - 1}), members[s - 1]);

        // Whole groups in another order: the group is not returned as it is
        Members.check(name + "Incl of all the positions backwards", base.Incl(Members.reversed(Members.all(s))), Members.reversed(members));
        Members.check(name + "Incl of all the positions, rotated", base.Incl(Members.pick(Members.all(s), rotated(s))), Members.pick(members, rotated(s)));
        Members.check(name + "Incl of all the positions in order", base.Incl(Members.all(s)), members);

        if(s > 1)
            Members.check(name + "Incl of the last and the first", base.Incl(new int[] {s - 1, 0}), Members.pick(members, s - 1, 0));

        if(s > 2)
        {
            Members.check(name + "Incl of two positions", base.Incl(new int[] {2, 0}), Members.pick(members, 2, 0));
            Members.check(name + "Incl of all but the first backwards", base.Incl(Members.range(s - 1, 1, -1)), Members.pick(members, Members.range(s - 1, 1, -1)));
        }
    }

    private static void excl(String name, Group base, int[] members) throws Exception
    {
        int s = members.length;

        Members.check(name + "Excl of nothing", base.Excl(new int[0]), members);
        Members.check(name + "Excl of the first", base.Excl(new int[] {0}), Members.drop(members, 0));
        Members.check(name + "Excl of the last", base.Excl(new int[] {s - 1}), Members.drop(members, s - 1));
        check(name + "Excl of all the positions", base.Excl(Members.all(s)));
        check(name + "Excl of all the positions backwards", base.Excl(Members.reversed(Members.all(s))));

        if(s > 1)
        {
            Members.check(name + "Excl of the last and the first", base.Excl(new int[] {s - 1, 0}), Members.drop(members, 0, s - 1));
            Members.check(name + "Excl of the odd positions", base.Excl(Members.range(1, s - 1, 2)), Members.drop(members, Members.range(1, s - 1, 2)));
        }
    }

    private static void ranges(String name, Group base, int[] members) throws Exception
    {
        int s = members.length;

        int[][][] triplets = {
                {{0, s - 1, 1}},
                {{s - 1, 0, -1}},
                {{0, s - 1, 2}},
                {{s - 1, 0, -2}},
                {{0, 0, 1}},
                {{s - 1, s - 1, 1}},
                {{0, s - 1, s + 5}},
                {{s - 1, 0, -(s + 5)}}};

        for(int[][] ranges : triplets)
        {
            String what = name + describe(ranges);
            int[] positions = positions(ranges);

            Members.check(what + " in Range_incl", base.Range_incl(ranges), Members.pick(members, positions));

            Group rest = base.Range_excl(ranges);
            int[] left = Members.drop(members, positions);

            if(left.length == 0)
                check(what + " in Range_excl", rest);
            else
                Members.check(what + " in Range_excl", rest, left);
        }

        if(s > 2)
        {
            // Several triplets, in the order that they are given
            int[][] some = {{s - 1, s - 1, 1}, {0, 1, 1}};

            Members.check(name + describe(some) + " in Range_incl", base.Range_incl(some), Members.pick(members, positions(some)));
            Members.check(name + describe(some) + " in Range_excl", base.Range_excl(some), Members.drop(members, positions(some)));
        }

        check(name + "no triplets in Range_incl", base.Range_incl(new int[0][3]));
        Members.check(name + "no triplets in Range_excl", base.Range_excl(new int[0][3]), members);
    }

    private static void errors(String name, Group base, int s) throws Exception
    {
        Members.rejects(name + "Incl of a position past the end", () -> base.Incl(new int[] {s}));
        Members.rejects(name + "Incl of a negative position", () -> base.Incl(new int[] {-1}));
        Members.rejects(name + "Excl of a position past the end", () -> base.Excl(new int[] {s}));
        Members.rejects(name + "Excl of a negative position", () -> base.Excl(new int[] {-1}));
        Members.rejects(name + "Incl of more positions than members", () -> base.Incl(new int[s + 1]));
        Members.rejects(name + "Incl of a position twice", () -> base.Incl(new int[] {0, 0}));
        Members.rejects(name + "Excl of a position twice", () -> base.Excl(new int[] {0, 0}));
        Members.rejects(name + "Range_incl of a position twice", () -> base.Range_incl(new int[][] {{0, 0, 1}, {0, 0, 1}}));
        Members.rejects(name + "Range_incl with a stride of 0", () -> base.Range_incl(new int[][] {{0, s - 1, 0}}));
        Members.rejects(name + "Range_excl with a stride of 0", () -> base.Range_excl(new int[][] {{0, s - 1, 0}}));
        Members.rejects(name + "Range_incl past the end", () -> base.Range_incl(new int[][] {{0, s, 1}}));
        Members.rejects(name + "Range_excl past the end", () -> base.Range_excl(new int[][] {{0, s, 1}}));
        Members.rejects(name + "Range_incl with a last rank past the end that the stride skips", () -> base.Range_incl(new int[][] {{0, s, s + 5}}));
        Members.rejects(name + "Range_incl from a negative position", () -> base.Range_incl(new int[][] {{-1, s - 1, 1}}));
    }

    /** {@code 1, 2, ..., s - 1, 0}. */
    private static int[] rotated(int s)
    {
        int[] out = new int[s];

        for(int i = 0; i < s; i++)
            out[i] = (i + 1) % s;

        return out;
    }

    private static int[] positions(int[][] ranges)
    {
        int[] out = new int[0];

        for(int[] triplet : ranges)
            out = concat(out, Members.range(triplet[0], triplet[1], triplet[2]));

        return out;
    }

    private static int[] concat(int[] a, int[] b)
    {
        int[] out = java.util.Arrays.copyOf(a, a.length + b.length);

        System.arraycopy(b, 0, out, a.length, b.length);

        return out;
    }

    private static String describe(int[][] ranges)
    {
        return java.util.Arrays.deepToString(ranges);
    }

    private static void check(String what, Group group, int... expected) throws Exception
    {
        Members.check(what, group, expected);
    }
}
