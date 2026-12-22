package mpi;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.ProcessID;


/** An ordered set of processes, each with a rank in the group. */
public class Group
{
    static final int EMPTY = -2;
    static final int NULL = -3;

    private ProcessID[] pids;
    private int size;
    private int myPID;
    private int myRank;

    Group(ProcessID[] pids, int myPID)
    {
        this.pids = pids;
        this.size = pids.length;
        this.myPID = myPID;

        if(myPID == MPI.UNDEFINED)
            this.myRank = MPI.UNDEFINED;
        else
            this.myRank = pids[myPID].getRank();

        if(myPID != MPI.UNDEFINED && !inGroup(this.myRank))
            throw new MPIErrIntern("The group should contain itself");
    }

    Group(Group group)
    {
        this.pids = new ProcessID[group.getPids().length];

        for (int i = 0; i < pids.length; i++)
            pids[i] = group.getPids()[i];

        this.size = pids.length;
        this.myPID = group.myPID;

        if(myPID == MPI.UNDEFINED)
            this.myRank = MPI.UNDEFINED;
        else
            this.myRank = pids[myPID].getRank();

        if(myPID != MPI.UNDEFINED && !inGroup(this.myRank))
            throw new MPIErrIntern("The group should contain itself");
    }

    Group(int type)
    {
        if(type == Group.NULL)
        {
            this.pids = null;
            this.size = MPI.UNDEFINED;
            this.myPID = MPI.UNDEFINED;
            this.myRank = MPI.UNDEFINED;
        }
        else if(type == Group.EMPTY)
        {
            this.pids = new ProcessID[0];
            this.size = 0;
            this.myPID = MPI.UNDEFINED;
            this.myRank = MPI.UNDEFINED;
        }
        else
            throw new MPIErrGroup("Group type unknown");
    }

    /**
     * Returns the size of the group.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_SIZE}.
     *
     * @return number of processes in the group
     */
    public int Size() throws MPIException
    {
        return this.size;
    }

    /**
     * Rank of this process in group.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_RANK}.
     * <p>
     * Result value is {@code MPI.UNDEFINED} if this process is not
     * a member of the group.
     *
     * @return rank of the calling process in the group
     */
    public int Rank() throws MPIException
    {
        return this.myPID;
    }

    /**
     * Translate ranks within first group to ranks within second group.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_TRANSLATE_RANKS}.
     *
     * @param group1 first group
     * @param ranks1 array of valid ranks in {@code group1}
     * @param group2 second group
     * @return array of corresponding ranks in {@code group2}, MPI_UNDEFINED when no correspondence exists.
     */
    public static int[] Translate_ranks(Group group1, int[] ranks1, Group group2) throws MPIException
    {
        int i,j;

        if(group1 == null || group2 == null)
            throw new MPIErrGroup("Error in Group.Translate_ranks(): it does not accept null groups as arguments.");

        for (i = 0; i < ranks1.length; i++)
        {
            if (ranks1[i] > (group1.size - 1) || ranks1[i] < 0)
                throw new MPIErrRank("Error in Group.Translate_ranks() method: args["+i+"] "+
                        "of integer array is bounded by [0-"+(group1.size-1)+"].");
        }

        int[] ranksGroup2 = group2.getGroupRanks();
        int[] ranksOut = new int[ranks1.length];

        for (i = 0; i < ranks1.length; i++)
        {
            int unique = group1.pids[ranks1[i]].getRank();

            ranksOut[i] = MPI.UNDEFINED;

            for (j = 0; j < ranksGroup2.length; j++)
            {
                if (unique == ranksGroup2[j])
                {
                    ranksOut[i] = j;
                    break;
                }
            }
        }
        return ranksOut;
    }

    /**
     * Compare two groups.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_COMPARE}.
     * <p>
     * {@code MPI.IDENT} results if the group members and group order are
     * exactly the same in both groups.  {@code MPI.SIMILAR} results if
     * the group members are the same but the order is different.
     * {@code MPI.UNEQUAL} results otherwise.
     *
     * @param group1 first group
     * @param group2 second group
     * @return result
     */
    public static int Compare(Group group1, Group group2) throws MPIException
    {
        if(group1 == null || group2 == null)
            throw new MPIErrGroup("Error in Group.Compare(): it does not accept null groups as arguments.");

        if(group1 == MPI.GROUP_NULL && group2 == MPI.GROUP_NULL)
            return MPI.IDENT;

        if((group1 == MPI.GROUP_EMPTY && group2 == MPI.GROUP_EMPTY)
                || (group1.size == 0 && group2.size == 0))
            return MPI.IDENT;

        if(group1 == MPI.GROUP_NULL || group2 == MPI.GROUP_NULL)
            return MPI.UNEQUAL;

        if(group1 == MPI.GROUP_EMPTY || group1.size == 0)
            return MPI.UNEQUAL;

        if(group2 == MPI.GROUP_EMPTY || group2.size == 0)
            return MPI.UNEQUAL;

        if(group1.size != group2.size)
            return MPI.UNEQUAL;

        int[] ranksGroup1 = group1.getGroupRanks();
        int[] ranksGroup2 = group2.getGroupRanks();
        boolean ident = true;

        for (int i = 0; i < ranksGroup1.length; i++)
        {
            if(ranksGroup1[i] != ranksGroup2[i])
            {
                ident = false;
                break;
            }
        }

        if (ident)
            return MPI.IDENT;

        boolean similar = true;

        for (int i = 0; i < ranksGroup1.length && similar; i++)
        {
            similar = false;

            for (int j = 0; j < ranksGroup2.length && !similar; j++)
                similar = ranksGroup1[i] == ranksGroup2[j];
        }

        if (similar)
            return MPI.SIMILAR;

        return MPI.UNEQUAL;
    }

    /**
     * Set union of two groups.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_UNION}.
     * <p>
     * Produces a group by combining the two input groups.
     *
     * @param group1 first group
     * @param group2 second group
     * @return union group
     */
    public static Group Union(Group group1, Group group2) throws MPIException
    {
        if(group1 == null || group2 == null)
            throw new MPIErrGroup("Error in Group.Union(): it does not accept null groups as arguments.");

        if(group1 == MPI.GROUP_NULL && group2 == MPI.GROUP_NULL)
            return MPI.GROUP_NULL;

        if(group1 == MPI.GROUP_NULL)
            return group2;

        if(group2 == MPI.GROUP_NULL)
            return group1;

        if((group1 == MPI.GROUP_EMPTY && group2 == MPI.GROUP_EMPTY)
                || (group1.size == 0 && group2.size == 0))
            return MPI.GROUP_EMPTY;

        if(group1 == MPI.GROUP_EMPTY || group1.size == 0)
            return group2;

        if(group2 == MPI.GROUP_EMPTY || group2.size == 0)
            return group1;

        Group group2_diff_group1 = Group.Difference(group2, group1);
        ProcessID[] newPids = new ProcessID[group1.size+group2_diff_group1.size];
        int myPID = MPI.UNDEFINED;
        int rank;

        if(newPids.length == 0)
            return MPI.GROUP_EMPTY;

        for (int i = 0; i < group1.size; i++)
        {
            rank = group1.getPids()[i].getRank();
            newPids[i] = new ProcessID(rank);

            if (group1.Rank() != MPI.UNDEFINED && rank == Group.getUniqueRank(group1))
                    myPID = i;
        }

        for (int i = 0; i < group2_diff_group1.size; i++)
        {
            rank = group2_diff_group1.getPids()[i].getRank();
            newPids[group1.size+i] = new ProcessID(rank);

            if (group2_diff_group1.Rank() != MPI.UNDEFINED && rank == Group.getUniqueRank(group2_diff_group1))
                    myPID = group1.size+i;
        }

        return new Group(newPids, myPID);
    }

    /**
     * Set intersection of two groups.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_INTERSECTION}.
     * <p>
     * The output group contains those processes that are in both group1 and group2.
     *
     * @param group1 first group
     * @param group2 second group
     * @return intersection group
     */
    public static Group Intersection(Group group1, Group group2) throws MPIException
    {
        if(group1 == null || group2 == null)
            throw new MPIErrGroup("Error in Group.Intersection(): it does not accept null groups as arguments.");

        if(group1 == MPI.GROUP_NULL || group2 == MPI.GROUP_NULL)
            return MPI.GROUP_NULL;

        if(group1 == MPI.GROUP_EMPTY || group1.size == 0 || group2 == MPI.GROUP_EMPTY || group2.size == 0)
            return MPI.GROUP_EMPTY;

        List<Integer> newRanks = Group.getRanks(group1, group2, true);
        ProcessID[] newPids = new ProcessID[newRanks.size()];
        int myPID = MPI.UNDEFINED;

        if(newPids.length == 0)
            return MPI.GROUP_EMPTY;

        for (int i = 0; i < newRanks.size(); i++)
        {
            newPids[i] = new ProcessID(newRanks.get(i));

            if (group1.Rank() != MPI.UNDEFINED && newRanks.get(i) == Group.getUniqueRank(group1))
                myPID = i;
        }

        return new Group(newPids, myPID);
    }

    /**
     * Makes a group from the difference of two groups.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_DIFFERENCE}.
     * <p>
     * Result contains all elements of the first group that are not in the second group.
     *
     * @param group1 first group
     * @param group2 second group
     * @return difference group
     */
    public static Group Difference(Group group1, Group group2) throws MPIException
    {
        if(group1 == null || group2 == null)
            throw new MPIErrGroup("Error in Group.Difference(): it does not accept null groups as arguments.");

        if(group1 == MPI.GROUP_NULL)
            return MPI.GROUP_NULL;

        if(group2 == MPI.GROUP_NULL)
            return group1;

        if(group1 == MPI.GROUP_EMPTY || group1.size == 0)
            return MPI.GROUP_EMPTY;

        if(group2 == MPI.GROUP_EMPTY || group2.size == 0)
            return group1;

        List<Integer> newRanks = Group.getRanks(group1, group2, false);
        ProcessID[] newPids = new ProcessID[newRanks.size()];
        int myPID = MPI.UNDEFINED;

        if(newPids.length == 0)
            return MPI.GROUP_EMPTY;

        for (int i = 0; i < newRanks.size(); i++)
        {
            newPids[i] = new ProcessID(newRanks.get(i));

            if (group1.Rank() != MPI.UNDEFINED && newRanks.get(i) == Group.getUniqueRank(group1))
                myPID = i;
        }

        return new Group(newPids, myPID);
    }

    private static List<Integer> getRanks(Group group1, Group group2, boolean common)
    {
        boolean found = false;
        List<Integer> newRanks = new ArrayList<>();

        for (int i = 0; i < group1.size; i++)
        {
            for (int j = 0; j < group2.size; j++)
            {
                if(group1.pids[i].getRank() == group2.pids[j].getRank())
                {
                    found = true;
                    break;
                }
            }

            if(found && common)
                newRanks.add(group1.pids[i].getRank());
            if(!found && !common)
                newRanks.add(group1.pids[i].getRank());

            found = false;
        }
        return newRanks;
    }

    /**
     * Create a subset group including specified processes.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_INCL}.
     * <p>
     * This method returns a new group object including all the ranks specified in
     * the argument array. Each item of the argument array should be a valid rank
     * in the calling group. The total number of items in argument array should not
     * be more than the size of the existing group. This method is a local operation.
     *
     * @param ranks ranks from this group to appear in new group
     * @return new group
     */
    public Group Incl(int[] ranks) throws MPIException
    {
        if(ranks == null)
            throw new MPIErrArg("Error in Group.Incl() method: ranks argument is null.");

        if(ranks.length == 0)
            return MPI.GROUP_EMPTY;

        if (ranks.length > this.size)
            throw new MPIErrArg("Error in Group.Incl() method: length of integer array <"+ranks.length+"> "+
                    "is greater than the size of the group <"+this.size+">.");

        boolean[] included = new boolean[this.size];

        for (int i = 0; i < ranks.length; i++)
        {
            if (ranks[i] > (this.size - 1) || ranks[i] < 0)
                throw new MPIErrRank("Error in Group.Incl() method: args["+i+"] "+
                        "of integer array is bounded by [0-"+(this.size-1)+"].");

            /* The ranks have to be distinct (MPI-1.3 5.3.2): a group with a process twice would break the translation of ranks */
            if (included[ranks[i]])
                throw new MPIErrArg("Error in Group.Incl() method: args["+i+"] <"+ranks[i]+"> of integer array is repeated.");

            included[ranks[i]] = true;
        }

        // The ranks are positions in this group, and the order of the new group is the one of the array, also if it has them all
        ProcessID[] newPids = new ProcessID[ranks.length];
        int myPID = MPI.UNDEFINED;

        for (int i = 0; i < ranks.length; i++)
        {
            newPids[i] = this.pids[ranks[i]];

            if (newPids[i].getRank() == this.myRank)
                myPID = i;
        }

        return new Group(newPids, myPID);
    }

    /**
     * Create a subset group excluding specified processes.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_EXCL}.
     * <p>
     * This method returns a new group object excluding all the ranks specified in
     * the argument array. Each item of the argument array should be a valid rank
     * in the calling group. The total number of items in argument array should not
     * be more than the size of the existing group. This method is a local operation.
     *
     * @param ranks ranks from this group <em>not</em> to appear in new group
     * @return new group
     */
    public Group Excl(int[] ranks) throws MPIException
    {
        if(ranks == null)
            throw new MPIErrArg("Error in Group.Excl() method: ranks argument is null.");

        if(ranks.length == 0)
            return this;

        if (ranks.length > this.size)
            throw new MPIErrArg("Error in Group.Excl() method: length of integer array <"+ranks.length+"> "+
                    "is greater than the size of the group <"+this.size+">.");

        boolean[] excluded = new boolean[this.size];
        int left = this.size;

        for (int i = 0; i < ranks.length; i++)
        {
            if (ranks[i] > (this.size - 1) || ranks[i] < 0)
                throw new MPIErrRank("Error in Group.Excl() method: args["+i+"] "+
                        "of integer array is bounded by [0-"+(this.size-1)+"].");

            if (excluded[ranks[i]])
                throw new MPIErrArg("Error in Group.Excl() method: args["+i+"] <"+ranks[i]+"> of integer array is repeated.");

            excluded[ranks[i]] = true;
            left--;
        }

        if(left == 0)
            return MPI.GROUP_EMPTY;

        ProcessID[] newPids = new ProcessID[left];
        int myPID = MPI.UNDEFINED;
        int next = 0;

        for (int i = 0; i < this.size; i++)
        {
            if (excluded[i])
                continue;

            newPids[next] = this.pids[i];

            if (newPids[next].getRank() == this.myRank)
                myPID = next;

            next++;
        }

        return new Group(newPids, myPID);
    }

    /**
     * Create a subset group including processes specified by strided intervals
     * of ranks.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_RANGE_INCL}.
     * <p>
     * The triplets are of the form (first rank, last rank, stride)
     * indicating ranks in this group to be included in the new group.
     * The size of the first dimension of {@code ranges} is the number
     * of triplets. The size of the second dimension is 3.
     *
     * @param ranges array of integer triplets
     * @return new group
     */
    public Group Range_incl(int[][] ranges) throws MPIException
    {
        return Incl(rangePositions(ranges, "Range_incl"));
    }

    /**
     * Create a subset group excluding processes speci ed by strided intervals
     * of ranks.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_RANGE_EXCL}.
     * <p>
     * Triplet array is defined as for {@code Range_incl}, the ranges
     * indicating ranks in this group to be excluded from the new group.
     *
     * @param ranges array of integer triplets
     * @return new group
     */
    public Group Range_excl(int[][] ranges) throws MPIException
    {
        return Excl(rangePositions(ranges, "Range_excl"));
    }

    /** The ranks of this group that the triplets (first, last, stride) cover, in the order that they are given. */
    private int[] rangePositions(int[][] ranges, String method) throws MPIException
    {
        if(ranges == null)
            throw new MPIErrArg("Error in Group."+method+"() method: ranges argument is null.");

        List<Integer> positions = new ArrayList<>();

        for (int i = 0; i < ranges.length; i++)
        {
            if (ranges[i] == null || ranges[i].length != 3)
                throw new MPIErrArg("Error in Group."+method+"() method: ranges["+i+"] is not a triplet (first rank, last rank, stride).");

            int firstRank = ranges[i][0];
            int lastRank = ranges[i][1];
            int stride = ranges[i][2];

            if (stride == 0)
                throw new MPIErrArg("Error in Group."+method+"() method: stride <"+stride+"> is 0.");

            if (stride > 0 && firstRank > lastRank)
                throw new MPIErrArg("Error in Group."+method+"() method: stride <"+stride+"> "+
                        "is greater than 0 and firstRank <"+firstRank+"> "+
                        "is greater than lastRank <"+lastRank+ ">.");

            if (stride < 0 && firstRank < lastRank)
                throw new MPIErrArg("Error in Group."+method+"() method: stride <"+stride+"> "+
                        "is less than 0 and firstRank <"+firstRank+"> "+
                        "is less than lastRank <"+lastRank+ ">.");

            if (firstRank < 0 || firstRank >= this.size || lastRank < 0 || lastRank >= this.size)
                throw new MPIErrRank("Error in Group."+method+"() method: ranges["+i+"] <"+firstRank+", "+lastRank+
                        "> is not bounded by [0-"+(this.size-1)+"].");

            for (int j = firstRank; j * stride <= lastRank * stride; j += stride)
                positions.add(j);
        }

        int[] out = new int[positions.size()];

        for (int i = 0; i < out.length; i++)
            out[i] = positions.get(i);

        return out;
    }

    /**
     * Destroy this group.
     * <p>
     * Java binding of the MPI operation {@code MPI_GROUP_FREE}.
     */
    // finalize() is part of the mpiJava 1.2 API, so it stays although it is deprecated in Java
    @Override
    @SuppressWarnings("deprecation")
    public void finalize() throws MPIException
    {
        this.pids = null;
    }

    /* The rank in this group of the process that has the unique rank given (MPI.UNDEFINED if it is not a member) */
    int rankOf(int uniqueRank)
    {
        if(uniqueRank >= 0 && uniqueRank < this.size && this.pids[uniqueRank].getRank() == uniqueRank)
            return uniqueRank;

        for(int i = 0; i < this.size; i++)
            if(this.pids[i].getRank() == uniqueRank)
                return i;

        return MPI.UNDEFINED;
    }

    boolean inGroup(int rank)
    {
        boolean found=false;

        for(int i=0;i<this.size;i++)
        {
            if(pids[i].getRank() == myRank)
            {
                found=true;
                break;
            }
        }
        return found;
    }

    ProcessID[] getPids()
    {
        return pids;
    }

    int[] getGroupRanks()
    {
        int[] ranks = new int[pids.length];

        for(int i=0;i<pids.length;i++)
            ranks[i] = pids[i].getRank();

        return ranks;
    }

    static int getUniqueRank(Group group)
    {
        return group.getPids()[group.myPID].getRank();
    }
}
