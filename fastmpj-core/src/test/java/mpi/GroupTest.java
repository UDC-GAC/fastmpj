package mpi;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Groups (MPI-1.3 5.3, mpiJava 1.2 4.?): an ordered set of processes, each known by its rank in the world. The constructors choose members by their rank in the group they are made from,
 * in the order in which they are given, and the set operations keep the order of the first group. The process that runs the test is the one at position {@code me} of the group, or no member
 * of it. These cases are computed by hand from the definitions; the groups of real jobs are checked by the programs of {@code it/mpi/group}.
 */
class GroupTest
{
    /** A group of the processes with these world ranks, in this order, seen by the process at position {@code me} (or by one that is not a member). */
    private static Group group(int me, int... worldRanks)
    {
        ProcessID[] pids = new ProcessID[worldRanks.length];

        for(int i = 0; i < pids.length; i++)
            pids[i] = new ProcessID(worldRanks[i]);

        return new Group(pids, me);
    }

    private static void assertMembers(Group group, String what, int... worldRanks)
    {
        assertEquals(worldRanks.length, group.Size(), what + ": size");
        assertArrayEquals(worldRanks, group.getGroupRanks(), what + ": members");
    }

    @Test
    void theSizeAndTheRankOfTheProcessThatAsks()
    {
        assertEquals(6, group(2, 0, 1, 2, 3, 4, 5).Size());
        assertEquals(2, group(2, 0, 1, 2, 3, 4, 5).Rank());
        assertEquals(0, group(0, 7, 3).Rank(), "the position, not the world rank");
        assertEquals(MPI.UNDEFINED, group(MPI.UNDEFINED, 0, 1, 2).Rank(), "not a member");
    }

    @Test
    void theEmptyGroupHasNoMembersAndTheNullGroupIsNotAGroup()
    {
        Group empty = new Group(Group.EMPTY);

        assertEquals(0, empty.Size());
        assertEquals(MPI.UNDEFINED, empty.Rank());
        assertEquals(MPI.UNDEFINED, new Group(Group.NULL).Size());
        assertThrows(MPIException.class, () -> new Group(12345));
    }

    @Test
    void inclTakesTheMembersByPositionInTheOrderGiven()
    {
        Group group = group(2, 10, 11, 12, 13, 14, 15);

        assertMembers(group.Incl(new int[] {3, 1, 5}), "Incl {3,1,5}", 13, 11, 15);
        assertEquals(MPI.UNDEFINED, group.Incl(new int[] {3, 1, 5}).Rank(), "the process is not in the new group");
        assertMembers(group.Incl(new int[] {2, 0}), "Incl {2,0}", 12, 10);
        assertEquals(0, group.Incl(new int[] {2, 0}).Rank(), "the process is the first of the new group");
        assertEquals(0, group.Incl(new int[0]).Size(), "Incl of nobody is the empty group");
    }

    @Test
    void exclRemovesTheMembersAndKeepsTheOrderOfTheRest()
    {
        Group group = group(2, 10, 11, 12, 13, 14, 15);

        assertMembers(group.Excl(new int[] {1, 3}), "Excl {1,3}", 10, 12, 14, 15);
        assertEquals(1, group.Excl(new int[] {1, 3}).Rank());
        assertMembers(group.Excl(new int[] {5, 0}), "Excl {5,0} in any order", 11, 12, 13, 14);
        assertMembers(group.Excl(new int[0]), "Excl of nobody", 10, 11, 12, 13, 14, 15);
        assertEquals(MPI.UNDEFINED, group.Excl(new int[] {2}).Rank(), "the process excluded itself");
        assertEquals(0, group.Excl(new int[] {0, 1, 2, 3, 4, 5}).Size());
    }

    @Test
    void aRankThatIsRepeatedOrNotInTheGroupIsAnError()
    {
        Group group = group(0, 10, 11, 12);

        assertThrows(MPIException.class, () -> group.Incl(new int[] {1, 1}));
        assertThrows(MPIException.class, () -> group.Incl(new int[] {3}));
        assertThrows(MPIException.class, () -> group.Incl(new int[] {-1}));
        assertThrows(MPIException.class, () -> group.Excl(new int[] {1, 1}));
        assertThrows(MPIException.class, () -> group.Excl(new int[] {3}));
        assertThrows(MPIException.class, () -> group.Excl(new int[] {-1}));
        assertThrows(MPIException.class, () -> group.Incl(null));
    }

    @Test
    void rangesAreTripletsOfFirstLastAndStride()
    {
        Group group = group(2, 10, 11, 12, 13, 14, 15);

        assertMembers(group.Range_incl(new int[][] {{0, 4, 2}, {5, 5, 1}}), "Range_incl {(0,4,2),(5,5,1)}", 10, 12, 14, 15);
        assertMembers(group.Range_incl(new int[][] {{5, 1, -2}}), "Range_incl {(5,1,-2)}", 15, 13, 11);
        assertMembers(group.Range_incl(new int[][] {{4, 0, -1}, {5, 5, 1}}), "Range_incl in the order of the ranges", 14, 13, 12, 11, 10, 15);
        assertMembers(group.Range_incl(new int[][] {{1, 5, 3}}), "the last rank is only a bound", 11, 14);
        assertMembers(group.Range_excl(new int[][] {{1, 3, 1}}), "Range_excl {(1,3,1)}", 10, 14, 15);
        assertMembers(group.Range_excl(new int[][] {{0, 4, 2}}), "Range_excl {(0,4,2)}", 11, 13, 15);
        assertEquals(0, group.Range_incl(new int[0][]).Size());
        assertMembers(group.Range_excl(new int[0][]), "Range_excl of no ranges", 10, 11, 12, 13, 14, 15);
    }

    @Test
    void aRangeThatIsNotValidIsAnError()
    {
        Group group = group(0, 10, 11, 12, 13);

        assertThrows(MPIException.class, () -> group.Range_incl(new int[][] {{0, 3, 0}}), "stride 0");
        assertThrows(MPIException.class, () -> group.Range_incl(new int[][] {{0, 4, 1}}), "last rank outside of the group");
        assertThrows(MPIException.class, () -> group.Range_incl(new int[][] {{-1, 2, 1}}), "first rank outside of the group");
        assertThrows(MPIException.class, () -> group.Range_incl(new int[][] {{0, 1}}), "not a triplet");
        assertThrows(MPIException.class, () -> group.Range_incl(new int[][] {{0, 3, 1}, {2, 2, 1}}), "a rank that comes twice");
        assertThrows(MPIException.class, () -> group.Range_incl(null));
        assertThrows(MPIException.class, () -> group.Range_excl(new int[][] {{0, 3, 0}}), "stride 0");
        assertThrows(MPIException.class, () -> group.Range_excl(null));
    }

    @Test
    void theRankInAnotherGroupOfTheSameProcessesOrUndefined()
    {
        Group first = group(0, 14, 12, 10), second = group(0, 10, 11, 12);

        assertArrayEquals(new int[] {MPI.UNDEFINED, 2, 0}, Group.Translate_ranks(first, new int[] {0, 1, 2}, second));
        assertArrayEquals(new int[] {2, MPI.UNDEFINED}, Group.Translate_ranks(first, new int[] {1, 0}, group(0, 99, 10, 12)), "in the order of the ranks asked");
        assertArrayEquals(new int[0], Group.Translate_ranks(first, new int[0], second));
        assertThrows(MPIException.class, () -> Group.Translate_ranks(first, new int[] {3}, second));
        assertThrows(MPIException.class, () -> Group.Translate_ranks(first, new int[] {-1}, second));
    }

    @Test
    void identicalMeansTheSameMembersInTheSameOrderAndSimilarTheSameMembers()
    {
        assertEquals(MPI.IDENT, Group.Compare(group(0, 1, 2, 3), group(0, 1, 2, 3)));
        assertEquals(MPI.SIMILAR, Group.Compare(group(0, 1, 2, 3), group(0, 3, 1, 2)));
        assertEquals(MPI.UNEQUAL, Group.Compare(group(0, 1, 2, 3), group(0, 1, 2, 4)));
        assertEquals(MPI.UNEQUAL, Group.Compare(group(0, 1, 2, 3), group(0, 1, 2)));
        assertEquals(MPI.UNEQUAL, Group.Compare(group(0, 1, 2), group(0, 2, 1, 3)));
        assertEquals(MPI.IDENT, Group.Compare(new Group(Group.EMPTY), new Group(Group.EMPTY)));
    }

    @Test
    void unionIntersectionAndDifferenceKeepTheOrderOfTheFirstGroup()
    {
        Group first = group(0, 5, 3, 1, 7), second = group(0, 7, 2, 3, 9);

        assertMembers(Group.Union(first, second), "Union", 5, 3, 1, 7, 2, 9);
        assertMembers(Group.Union(second, first), "Union the other way", 7, 2, 3, 9, 5, 1);
        assertMembers(Group.Intersection(first, second), "Intersection", 3, 7);
        assertMembers(Group.Intersection(second, first), "Intersection the other way", 7, 3);
        assertMembers(Group.Difference(first, second), "Difference", 5, 1);
        assertMembers(Group.Difference(second, first), "Difference the other way", 2, 9);
        assertMembers(Group.Union(first, first), "Union with itself", 5, 3, 1, 7);
        assertMembers(Group.Intersection(first, first), "Intersection with itself", 5, 3, 1, 7);
        assertEquals(0, Group.Difference(first, first).Size(), "Difference with itself");
        assertEquals(0, Group.Intersection(first, group(0, 100, 101)).Size(), "Intersection of disjoint groups");
        assertMembers(Group.Union(first, new Group(Group.EMPTY)), "Union with the empty group", 5, 3, 1, 7);
    }

    /** The process is world rank 1: the third of the first group and the second of the second one. */
    @Test
    void theRankOfTheProcessThatAsksIsRecomputedInTheNewGroups()
    {
        Group first = group(2, 5, 3, 1, 7), second = group(1, 7, 1, 3, 9);

        assertEquals(2, Group.Union(first, second).Rank());
        assertEquals(1, Group.Union(second, first).Rank());
        assertEquals(1, Group.Intersection(first, second).Rank());
        assertEquals(MPI.UNDEFINED, Group.Difference(first, second).Rank());
        assertEquals(MPI.UNDEFINED, Group.Difference(second, first).Rank());
    }

    @Test
    void aProcessThatIsOnlyInTheSecondGroupFindsItselfInTheUnion()
    {
        Group first = group(MPI.UNDEFINED, 5, 3, 8, 7), second = group(1, 7, 1, 3, 9);

        assertMembers(Group.Union(first, second), "Union", 5, 3, 8, 7, 1, 9);
        assertEquals(4, Group.Union(first, second).Rank());
        assertEquals(MPI.UNDEFINED, Group.Union(first, first).Rank());
        assertMembers(Group.Intersection(second, group(0, 1, 9)), "Intersection", 1, 9);
        assertEquals(0, Group.Intersection(second, group(0, 1, 9)).Rank(), "a process in both groups is in the intersection");
    }

    @Test
    void aGroupOfOneProcessIsAGroup()
    {
        Group alone = group(0, 5);

        assertEquals(1, alone.Size());
        assertEquals(0, alone.Rank());
        assertMembers(alone.Incl(new int[] {0}), "Incl of the only member", 5);
        assertEquals(0, alone.Excl(new int[] {0}).Size());
    }

    @Test
    void aCopyOfAGroupHasTheSameMembersAndTheSameRank()
    {
        Group group = group(2, 5, 3, 1, 7), copy = new Group(group);

        assertMembers(copy, "copy", 5, 3, 1, 7);
        assertEquals(2, copy.Rank());
        assertEquals(MPI.UNDEFINED, new Group(group(MPI.UNDEFINED, 5, 3)).Rank());
    }

    @Test
    void theRankOfAProcessInAGroupFromItsWorldRank()
    {
        Group group = group(0, 7, 3, 5), world = group(0, 0, 1, 2, 3);

        assertEquals(0, group.rankOf(7));
        assertEquals(1, group.rankOf(3));
        assertEquals(2, group.rankOf(5));
        assertEquals(MPI.UNDEFINED, group.rankOf(0));
        assertEquals(MPI.UNDEFINED, group.rankOf(1));
        assertEquals(MPI.UNDEFINED, group.rankOf(-1));
        assertEquals(MPI.UNDEFINED, group.rankOf(100));
        assertEquals(3, world.rankOf(3));
        assertEquals(MPI.UNDEFINED, world.rankOf(4));
    }

    /** Both the predefined empty group and a group of no processes that was made some other way. */
    @Test
    void theEmptyGroupIsTheNeutralElementOfTheSetOperations()
    {
        Group group = group(0, 5, 3, 1);

        for(Group empty : new Group[] {MPI.GROUP_EMPTY, new Group(Group.EMPTY), group(MPI.UNDEFINED)})
        {
            assertEquals(MPI.IDENT, Group.Compare(empty, empty));
            assertEquals(MPI.IDENT, Group.Compare(empty, MPI.GROUP_EMPTY));
            assertEquals(MPI.IDENT, Group.Compare(MPI.GROUP_EMPTY, empty));
            assertEquals(MPI.UNEQUAL, Group.Compare(empty, group));
            assertEquals(MPI.UNEQUAL, Group.Compare(group, empty));
            assertMembers(Group.Union(empty, group), "Union with the empty group first", 5, 3, 1);
            assertMembers(Group.Union(group, empty), "Union with the empty group second", 5, 3, 1);
            assertEquals(0, Group.Union(empty, empty).Size());
            assertEquals(0, Group.Intersection(empty, group).Size());
            assertEquals(0, Group.Intersection(group, empty).Size());
            assertEquals(0, Group.Difference(empty, group).Size());
            assertMembers(Group.Difference(group, empty), "Difference with the empty group", 5, 3, 1);
        }
    }

    @Test
    void aNullGroupIsAnErrorInEveryOperation()
    {
        Group group = group(0, 5, 3, 1);

        assertThrows(MPIException.class, () -> Group.Translate_ranks(null, new int[0], group));
        assertThrows(MPIException.class, () -> Group.Translate_ranks(group, new int[0], null));
        assertThrows(MPIException.class, () -> Group.Compare(null, group));
        assertThrows(MPIException.class, () -> Group.Compare(group, null));
        assertThrows(MPIException.class, () -> Group.Union(null, group));
        assertThrows(MPIException.class, () -> Group.Union(group, null));
        assertThrows(MPIException.class, () -> Group.Intersection(null, group));
        assertThrows(MPIException.class, () -> Group.Intersection(group, null));
        assertThrows(MPIException.class, () -> Group.Difference(null, group));
        assertThrows(MPIException.class, () -> Group.Difference(group, null));
    }
}
