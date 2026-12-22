package es.udc.gac.fastmpj.it.mpi.group;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Group;
import mpi.MPI;

/**
 * Set operations on groups (MPI-1.1 5.3.2): {@code MPI_Group_union} has the members of the first group in its order and
 * then those of the second group that are not in the first, in its order; {@code MPI_Group_intersection} and
 * {@code MPI_Group_difference} have the members of the first group, in its order, that are (or are not) in the second;
 * an empty result is {@code MPI_GROUP_EMPTY}. Every pair of a set of groups with different sizes and orders, the empty
 * group included, is checked against the same operation on lists, and so are some results that are used again.
 */
@MpiProgram(np = {1, 4, 6})
public class GroupSetOps
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        Group world = MPI.COMM_WORLD.Group();

        int[][] lists = {
                Members.all(n),
                Members.reversed(Members.all(n)),
                Members.range(0, n - 1, 2),
                n > 1 ? Members.range(1, n - 1, 2) : new int[0],
                Members.range(n - 1, 1, -1),
                Members.all(n / 2),
                Members.union(n > 1 ? Members.range(1, n - 1, 2) : new int[0], Members.range(0, n - 1, 2)),
                new int[0]};

        Group[] groups = new Group[lists.length];

        for(int i = 0; i < groups.length; i++)
        {
            groups[i] = lists[i].length == 0 ? MPI.GROUP_EMPTY : world.Incl(lists[i]);
            Members.check("the group " + i, groups[i], lists[i]);
        }

        for(int i = 0; i < groups.length; i++)
            for(int j = 0; j < groups.length; j++)
            {
                String pair = " of the groups " + i + " and " + j;

                Members.check("Union" + pair, Group.Union(groups[i], groups[j]), Members.union(lists[i], lists[j]));
                Members.check("Intersection" + pair, Group.Intersection(groups[i], groups[j]), Members.intersection(lists[i], lists[j]));
                Members.check("Difference" + pair, Group.Difference(groups[i], groups[j]), Members.difference(lists[i], lists[j]));
            }

        // The result of an operation is a group like any other
        for(int i = 0; i < groups.length; i++)
            for(int j = 0; j < groups.length; j++)
            {
                Group union = Group.Union(groups[i], groups[j]);
                Group common = Group.Intersection(groups[i], groups[j]);
                int[] unionList = Members.union(lists[i], lists[j]);
                int[] commonList = Members.intersection(lists[i], lists[j]);
                String pair = " of the groups " + i + " and " + j;

                Members.check("Difference of the union and the intersection" + pair, Group.Difference(union, common), Members.difference(unionList, commonList));
                Members.check("Union of the intersection and the difference" + pair, Group.Union(common, Group.Difference(groups[i], groups[j])),
                        Members.union(commonList, Members.difference(lists[i], lists[j])));
                Members.check("Intersection of the union with the first group" + pair, Group.Intersection(union, groups[i]), lists[i]);
            }

        // The group that has all the members, in either order, is the first one of the union
        Check.equal(MPI.IDENT, Group.Compare(Group.Union(groups[0], groups[1]), groups[0]), "the union of the world and the world backwards");
        Check.equal(MPI.IDENT, Group.Compare(Group.Union(groups[1], groups[0]), groups[1]), "the union of the world backwards and the world");

        Check.done();
        MPI.Finalize();
    }
}
