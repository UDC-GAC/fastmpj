package es.udc.gac.fastmpj.it.mpi.group;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Group;
import mpi.MPI;

/**
 * Groups and their inquiries (MPI-1.1 5.3.1 and 5.3.2): {@code MPI_Group_size}, {@code MPI_Group_rank} (which is
 * {@code MPI_UNDEFINED} for a process that is not a member), {@code MPI_Group_translate_ranks} (the rank in the second
 * group, {@code MPI_UNDEFINED} for a process that is not in it) and {@code MPI_Group_compare}: {@code IDENT} for the same
 * members in the same order, {@code SIMILAR} for the same members in another order, {@code UNEQUAL} for the rest, also for
 * two groups of the same size with different members.
 */
@MpiProgram(np = {1, 4, 6})
public class GroupBasics
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        Group world = MPI.COMM_WORLD.Group();

        Members.check("the group of COMM_WORLD", world, Members.all(n));
        Check.equal(me, world.Rank(), "rank in the group of COMM_WORLD");

        Check.equal(0, MPI.GROUP_EMPTY.Size(), "MPI.GROUP_EMPTY.Size()");
        Check.equal(MPI.UNDEFINED, MPI.GROUP_EMPTY.Rank(), "MPI.GROUP_EMPTY.Rank()");

        int[] evens = Members.range(0, n - 1, 2);
        int[] odds = n > 1 ? Members.range(1, n - 1, 2) : new int[0];
        int[] backwards = Members.reversed(Members.all(n));

        Group evenGroup = world.Incl(evens);
        Group backwardsGroup = world.Incl(backwards);

        Members.check("the even ranks", evenGroup, evens);
        Members.check("the ranks backwards", backwardsGroup, backwards);

        translate(n, world, evenGroup, backwardsGroup, evens, backwards);
        compare(n, world, evenGroup, backwardsGroup);

        Check.done();
        MPI.Finalize();
    }

    private static void translate(int n, Group world, Group evenGroup, Group backwardsGroup, int[] evens, int[] backwards) throws Exception
    {
        int[] everyone = Members.all(n);

        int[] toEvens = new int[n];

        for(int rank = 0; rank < n; rank++)
            toEvens[rank] = Members.indexOf(evens, rank);

        Check.equal(toEvens, Group.Translate_ranks(world, everyone, evenGroup), "Translate_ranks world to the even ranks");

        int[] inEvens = Members.all(evens.length);

        Check.equal(evens, Group.Translate_ranks(evenGroup, inEvens, world), "Translate_ranks the even ranks to world");

        // The rank in a group that is not the group of COMM_WORLD: neither of these is the identity
        int[] toBackwards = new int[evens.length];

        for(int i = 0; i < evens.length; i++)
            toBackwards[i] = Members.indexOf(backwards, evens[i]);

        Check.equal(toBackwards, Group.Translate_ranks(evenGroup, inEvens, backwardsGroup), "Translate_ranks the even ranks to the ranks backwards");

        int[] backToEvens = new int[n];

        for(int i = 0; i < n; i++)
            backToEvens[i] = Members.indexOf(evens, backwards[i]);

        Check.equal(backToEvens, Group.Translate_ranks(backwardsGroup, everyone, evenGroup), "Translate_ranks the ranks backwards to the even ranks");

        // Only the ranks that are asked for, in the order that they are asked for
        if(n > 1)
        {
            int[] some = {n - 1, 0};

            Check.equal(new int[] {Members.indexOf(backwards, n - 1), Members.indexOf(backwards, 0)}, Group.Translate_ranks(world, some, backwardsGroup),
                    "Translate_ranks of some ranks");
        }

        Check.equal(new int[0], Group.Translate_ranks(world, new int[0], evenGroup), "Translate_ranks of no ranks");

        int[] nobody = new int[n];

        java.util.Arrays.fill(nobody, MPI.UNDEFINED);

        Check.equal(nobody, Group.Translate_ranks(world, everyone, MPI.GROUP_EMPTY), "Translate_ranks to MPI.GROUP_EMPTY");

        Members.rejects("Translate_ranks of a rank that is not in the group", () -> Group.Translate_ranks(world, new int[] {n}, evenGroup));
        Members.rejects("Translate_ranks of a negative rank", () -> Group.Translate_ranks(world, new int[] {-1}, evenGroup));
    }

    private static void compare(int n, Group world, Group evenGroup, Group backwardsGroup) throws Exception
    {
        Check.equal(MPI.IDENT, Group.Compare(world, world), "Compare a group with itself");
        Check.equal(MPI.IDENT, Group.Compare(world, MPI.COMM_WORLD.Group()), "Compare two groups of COMM_WORLD");
        Check.equal(MPI.IDENT, Group.Compare(evenGroup, world.Incl(Members.range(0, n - 1, 2))), "Compare two groups made the same way");
        Check.equal(MPI.IDENT, Group.Compare(MPI.GROUP_EMPTY, MPI.GROUP_EMPTY), "Compare MPI.GROUP_EMPTY with itself");

        if(n > 1)
        {
            Check.equal(MPI.SIMILAR, Group.Compare(world, backwardsGroup), "Compare the same members in another order");
            Check.equal(MPI.SIMILAR, Group.Compare(backwardsGroup, world), "Compare the same members in another order, the other way");
            Check.equal(MPI.UNEQUAL, Group.Compare(world, evenGroup), "Compare groups of different size");

            int half = n / 2;
            Group low = world.Incl(Members.all(half));
            Group high = world.Incl(Members.range(half, 2 * half - 1, 1));

            Check.equal(MPI.UNEQUAL, Group.Compare(low, high), "Compare groups of the same size with different members");
            Check.equal(MPI.UNEQUAL, Group.Compare(high, low), "Compare groups of the same size with different members, the other way");

            // One member of difference, and in a different order as well
            if(n > 2)
            {
                Group a = world.Incl(new int[] {0, 1});
                Group b = world.Incl(new int[] {2, 0});

                Check.equal(MPI.UNEQUAL, Group.Compare(a, b), "Compare groups that share one member");
            }
        }
        else
            Check.equal(MPI.IDENT, Group.Compare(world, backwardsGroup), "Compare the group of one process with itself backwards");

        Check.equal(MPI.UNEQUAL, Group.Compare(world, MPI.GROUP_EMPTY), "Compare a group with MPI.GROUP_EMPTY");
        Check.equal(MPI.UNEQUAL, Group.Compare(MPI.GROUP_EMPTY, world), "Compare MPI.GROUP_EMPTY with a group");
    }
}
