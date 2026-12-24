package mpi;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;

/**
 * A communicator of one group of processes. It has the collective operations and creates other communicators.
 */
public class Intracomm extends Comm
{
    private static final Map<String,String> properties = CollectiveConfig.load();

    /* COLLECTIVE TAGS */
    static final int BARRIER_TAG =    		34000;
    static final int BCAST_TAG =      		36000;
    static final int GATHER_TAG =     		38000;
    static final int GATHERV_TAG =   	 	40000;
    static final int SCATTER_TAG =   	 	42000;
    static final int SCATTERV_TAG =  	 	44000;
    static final int ALLGATHER_TAG = 	 	46000;
    static final int ALLGATHERV_TAG = 		48000;
    static final int ALLTOALL_TAG =   		50000;
    static final int ALLTOALLV_TAG =  		52000;
    static final int REDUCE_TAG =     		54000;
    static final int ALLREDUCE_TAG =  		56000;
    static final int REDUCE_SCATTER_TAG =	58000;
    static final int SCAN_TAG =       		60000;

    /* COMM TAGS */

    /* Constructor used to create the COMM_NULL intra-communicator */
    Intracomm()
    {
        super();
        this.setIntercomm(false);
    }

    /* Constructor used to create the rest of intra-communicators */
    Intracomm(Device device, Group group, int context)
    {
        super(device, group, context);
        this.setIntercomm(false);
        this.createContexts(group.getPids());
    }

    /**
     * Activate/deactivate the automatic algorithm selection for collective operations
     */
    private static boolean SELECT_AUTO = true;

    /** The temporary arrays of the algorithms. The ones that wait to be used again take 64 MiB at most, as the copies of the messages in ibvx. */
    private static final ScratchArrays SCRATCH = new ScratchArrays(64L << 20);

    /**
     * MST-algorithm for broadcast
     */
    static final int MST_BCAST   = 1;
    /**
     * Non-Blocking FT algorithm for broadcast
     */
    static final int NB_BCAST    = 2;
    /**
     * Blocking FT algorithm for broadcast
     */
    static final int B_BCAST     = 3;
    /**
     * Duplex algorithm for broadcast
     */
    static final int DUP_BCAST  = 4;
    /**
     * FaT algorithm for broadcast
     */
    static final int FaT_BCAST 	= 5;

    /**
     * Non-Blocking FT algorithm for gather
     */
    static final int NB_GATHER = 10;
    /**
     * MST-algorithm for gather
     */
    static final int MST_GATHER	 = 11;
    /**
     * Non-Blocking FT algorithm version 1 for gather
     */
    static final int NB1_GATHER	 = 12;
    /**
     * Blocking FT algorithm for gather
     */
    static final int B_GATHER	 = 13;

    /**
     * Non-Blocking FT algorithm for scatter
     */
    static final int NB_SCATTER = 20;
    /**
     * MST-algorithm for scatter
     */
    static final int MST_SCATTER = 21;

    /**
     * Non-Blocking FT algorithm for gatherv
     */
    static final int NB_GATHERV = 30;
    /**
     * MST-algorithm for gatherv
     */
    static final int MST_GATHERV	 = 31;
    /**
     * Non-Blocking FT algorithm version 1 for gatherv
     */
    static final int NB1_GATHERV	 = 32;
    /**
     * Blocking FT algorithm for gatherv
     */
    static final int B_GATHERV	 = 33;

    /**
     * Non-Blocking FT algorithm for scatterv
     */
    static final int NB_SCATTERV = 40;
    /**
     * MST-algorithm for scatterv
     */
    static final int MST_SCATTERV = 41;

    /**
     * Non-Blocking FT algorithm for Allgather
     */
    static final int NB_ALLGATHER = 50;
    /**
     * Non-Blocking BDE-algorithm for Allgather
     */
    static final int NB_BDE_ALLGATHER   = 51;
    /**
     * Blocking BKT-algorithm for Allgather
     */
    static final int B_BKT_ALLGATHER    = 52;
    /**
     * Duplex algorithm for Allgather
     */
    static final int DUPLEX_ALLGATHER = 53;
    /**
     * Non-Blocking BKT-algorithm for Allgather
     */
    static final int NB_BKT_ALLGATHER   = 54;
    /**
     * BT (Exotic) algorithm for Allgather
     */
    static final int BTe_ALLGATHER   = 55;

    /**
     * Non-Blocking FT algorithm for Allgatherv
     */
    static final int NB_ALLGATHERV = 60;
    /**
     * Non-Blocking BDE-algorithm for Allgatherv
     */
    static final int NB_BDE_ALLGATHERV   = 61;
    /**
     * Blocking BKT-algorithm for Allgatherv
     */
    static final int B_BKT_ALLGATHERV    = 62;
    /**
     * Duplex algorithm for Allgatherv
     */
    static final int DUPLEX_ALLGATHERV = 63;
    /**
     * Non-Blocking BKT-algorithm for Allgatherv
     */
    static final int NB_BKT_ALLGATHERV   = 64;
    /**
     * BT (Exotic) algorithm for Allgatherv
     */
    static final int BTe_ALLGATHERV   = 65;

    /**
     * Non-Blocking FT algorithm for Alltoall
     */
    static final int NB_ALLTOALL = 70;
    /**
     * Non-Blocking FT algorithm version 1 for Alltoall
     */
    static final int NB1_ALLTOALL     = 71;
    /**
     * Non-Blocking FT algorithm version 2 for Alltoall
     */
    static final int NB2_ALLTOALL    = 72;
    /**
     * Blocking FT algorithm for Alltoall
     */
    static final int B_ALLTOALL   = 73;

    /**
     * Non-Blocking FT algorithm for Alltoallv
     */
    static final int NB_ALLTOALLV = 80;
    /**
     * Non-Blocking FT algorithm version 1 for Alltoallv
     */
    static final int NB1_ALLTOALLV     = 81;
    /**
     * Non-Blocking FT algorithm version 2 for Alltoallv
     */
    static final int NB2_ALLTOALLV    = 82;
    /**
     * Blocking FT algorithm for Alltoallv
     */
    static final int B_ALLTOALLV   = 83;

    /**
     * Non-Blocking FT algorithm for Reduce
     */
    static final int NB_REDUCE = 90;
    /**
     * MST-algorithm for Reduce
     */
    static final int MST_REDUCE	= 91;
    /**
     * Blocking FT algorithm for Reduce
     */
    static final int B_REDUCE	= 92;

    /**
     * Non-Blocking FT algorithm Allreduce
     */
    static final int NB_ALLREDUCE  = 100;
    /**
     * Blocking BDE-algorithm for Allreduce
     */
    static final int B_BDE_ALLREDUCE    = 101;
    /**
     * Non-Blocking BDE-algorithm for Allreduce
     */
    static final int NB_BDE_ALLREDUCE   = 102;
    /**
     * Duplex algorithm for Allreduce
     */
    static final int DUPLEX_ALLREDUCE = 103;
    /**
     * BT (Exotic) algorithm for Allreduce
     */
    static final int BTe_ALLREDUCE = 104;

    /**
     * Duplex algorithm for Reduce-Scatter
     */
    static final int DUPLEX_REDUCESCATTER = 110;
    /**
     * Blocking BDE-algorithm for Reduce-Scatter
     */
    static final int B_BDE_REDUCESCATTER    = 111;
    /**
     * Non-Blocking BDE-algorithm for Reduce-Scatter
     */
    static final int NB_BDE_REDUCESCATTER   = 112;
    /**
     * Blocking BKT-algorithm for Reduce-Scatter
     */
    static final int B_BKT_REDUCESCATTER    = 113;
    /**
     * Non-Blocking BKT-algorithm for Reduce-Scatter
     */
    static final int NB_BKT_REDUCESCATTER   = 114;

    /**
     * Non-Blocking FT algorithm
     */
    static final int NB_SCAN = 120;
    /**
     * OneToOne algorithm for Scan
     */
    static final int UN_SCAN = 121;

    /**
     * BT (Exotic) algorithm for Barrier
     */
    static final int BTe_BARRIER = 130;
    /**
     * Duplex algorithm for Barrier
     */
    static final int DUPLEX_BARRIER = 131;
    /**
     * BT algorithm for Barrier
     */
    static final int BT_BARRIER = 132;
    /**
     * Duplex algorithm for Barrier (Optimized)
     */
    static final int DUPLEX_BARRIER_OPT = 133;


    /**
     * Manual-selected algorithm for Bcast
     */
    private static final int optionBcast = B_BCAST;
    /**
     * Manual-selected algorithm for Gather
     */
    private static final int optionGather = NB_GATHER;
    /**
     * Manual-selected algorithm for Scatter
     */
    private static final int optionScatter = NB_SCATTER;
    /**
     * Manual-selected algorithm for Gatherv
     */
    private static final int optionGatherv = NB_GATHERV;
    /**
     * Manual-selected algorithm for Scatterv
     */
    private static final int optionScatterv = NB_SCATTERV;
    /**
     * Manual-selected algorithm for Allgather
     */
    private static final int optionAllgather = NB_ALLGATHER;
    /**
     * Manual-selected algorithm for Allgatherv
     */
    private static final int optionAllgatherv = NB_ALLGATHERV;
    /**
     * Manual-selected algorithm for Alltoall
     */
    private static final int optionAlltoall = NB_ALLTOALL;
    /**
     * Manual-selected algorithm for Alltoallv
     */
    private static final int optionAlltoallv = NB_ALLTOALLV;
    /**
     * Manual-selected algorithm for Reduce
     */
    private static final int optionReduce = NB_REDUCE;
    /**
     * Manual-selected algorithm for Allreduce
     */
    private static final int optionAllreduce = NB_ALLREDUCE;
    /**
     * Manual-selected algorithm for Reduce-Scatter
     */
    private static final int optionReducescatter = DUPLEX_REDUCESCATTER;
    /**
     * Manual-selected algorithm for Scan
     */
    private static final int optionScan = NB_SCAN;
    /**
     * Manual-selected algorithm for Barrier
     */
    private static final int optionBarrier = DUPLEX_BARRIER_OPT;

    /**
     * Default message size in collective algorithm selection
     */
    static final int SIZE_DEFAULT = 512;
    /**
     * Default number of processes in collective algorithm selection
     */
    static final int PROC_DEFAULT = 16;

    @Override
    public Group Group() throws MPIException
    {
        checkComm("Group");
        return this.getGroup();
    }

    @Override
    public int Rank() throws MPIException
    {
        checkComm("Rank");
        return this.getGroup().Rank();
    }

    @Override
    public int Size() throws MPIException
    {
        checkComm("Size");
        return this.getGroup().Size();
    }

    @Override
    public Object clone() throws MPIException
    {
        checkComm("clone");
        return this.Create(this.getGroup());
    }

    /**
     * Creates a new communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_CREATE}.
     * <p>
     * This method creates a new communicator with communication group defined
     * by group and a new context. The call is erroneous if group is not a subset
     * of the group associated with this intra-communicator. This method returns
     * MPI.COMM_NULL to processes that are not in group. Note that the call is to
     * be executed by all processes in this intra-communicator, even if they do not
     * belong to the new group. This call applies only to intra-communicators.
     *
     * @param group group which is a subset of the group of this communicator
     * @return new communicator
     */
    public Intracomm Create(Group group) throws MPIException
    {
        checkComm("Create");
        if(Group.Difference(group, this.Group()) != MPI.GROUP_EMPTY)
            throw error(new MPIErrGroup("Error in Comm.Create() method: "+
            "The group specified as argument must be a subset of the group associated with this intra-communicator."));

        int context = GetNewIntracommContext();

        if (group.Rank() == MPI.UNDEFINED)
            return (Intracomm) MPI.COMM_NULL;

        return passErrhandlerTo(new Intracomm(this.getDevice(), group, context));
    }

    /**
     * Partition the group associated with this communicator and create
     * a new communicator within each subgroup.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_SPLIT}.
     * <p>
     * This function partitions the group associated with this communicator into
     * disjoint subgroups, one for each value of color. Each subgroup contains all
     * processes of the same color. Within each subgroup, the processes are ranked
     * in the order defined by the value of the argument key, with ties broken according
     * to their rank in the old group. A new communicator is created for each subgroup
     * and returned. A process may supply the color value {@code MPI.UNDEFINED}, in which
     * case this method returns {@code MPI.COMM_NULL}. The value of color must be
     * nonnegative. This call applies only to intra-communicators.
     *
     * @param color control of subset assignment. Processes with the same color are in the same new communicator
     * @param key control of rank assignment
     * @return new communicator
     */
    public Intracomm Split(int color, int key) throws MPIException
    {
        checkComm("Split");
        if(color < 0 && color != MPI.UNDEFINED)
            throw error(new MPIErrArg("Error in Intracomm.Split() method: "+
                    "The color argument is <"+color+"> and it is restricted to be nonnegative or MPI.UNDEFINED."));

        int size = this.Size();
        int rank = this.Rank();
        int[] mine = {color, key};
        int[] all = new int[2*size];

        this.Allgather(mine, 0, 2, MPI.INT, all, 0, 2, MPI.INT);

        /* The ranks that have my color, by key and, if the keys are equal, by rank (the sort is stable and they are in order of rank) */
        List<Integer> mates = new ArrayList<>();

        if(color != MPI.UNDEFINED)
        {
            for(int i = 0; i < size; i++)
                if(all[2*i] == color)
                    mates.add(i);

            mates.sort((a, b) -> Integer.compare(all[2*a+1], all[2*b+1]));
        }

        /* The context is allocated by everybody, also by those that get MPI.COMM_NULL: the new communicators do not share any process, so
         * they can share it */
        int context = GetNewIntracommContext();

        if(color == MPI.UNDEFINED)
            return (Intracomm) MPI.COMM_NULL;

        ProcessID[] oldPids = this.Group().getPids();
        ProcessID[] newPids = new ProcessID[mates.size()];
        int myPID = MPI.UNDEFINED;

        for(int i = 0; i < newPids.length; i++)
        {
            newPids[i] = oldPids[mates.get(i)];

            if(mates.get(i) == rank)
                myPID = i;
        }

        return passErrhandlerTo(new Intracomm(this.getDevice(), new Group(newPids, myPID), context));
    }

    /* A predefined operation tells the basic types apart, so a reduction of a derived type with one combines the elements of the items with their basic type (an extension of MPI-1.3 4.9.1,
     * which defines them only for the predefined types; mpiJava 1.2 gives every derived type one basic type). The pairs of MAXLOC and MINLOC are the derived types that they have to see as they are. */
    private static boolean reducesElements(Datatype type, Op op)
    {
        return op.userFunction() == null && type instanceof DerivedDatatype && type != MPI.SHORT2 && type != MPI.INT2 && type != MPI.LONG2 && type != MPI.FLOAT2 && type != MPI.DOUBLE2;
    }

    private void checkElementwise(Op op) throws MPIException
    {
        if(op == MPI.MAXLOC || op == MPI.MINLOC)
            throw error(new MPIErrOp("MAXLOC and MINLOC work only with the pair types MPI.SHORT2, MPI.INT2, MPI.LONG2, MPI.FLOAT2 and MPI.DOUBLE2, not with a derived datatype."));
    }

    /* The function of the user gets whole items and the type of the reduction (MPI-1.3 4.9.4): a block of elements is reduced as it is, and any other type is moved packed with a type that
     * is a block of as many elements and a function that puts the items where the type has them. */	/* The root of a collective operation is a rank of the communicator (MPI-1.3 7.3: MPI_ERR_ROOT) */
    private void checkRoot(String method, int root) throws MPIException
    {
        if(root < 0 || root >= this.Size())
            throw error(new MPIErrRoot("Error in Intracomm." + method + "() method: the root <" + root + "> is not a rank of the communicator, which has " + this.Size() + " processes."));
    }

    private void checkOp(String method, Op op) throws MPIException
    {
        if(op == null)
            throw error(new MPIErrOp("Error in Intracomm." + method + "() method: the operation is null."));
    }


    private static boolean reducesLayout(Datatype type, Op op)
    {
        return op.userFunction() != null && !type.isDense();
    }

    private static Datatype packedItem(Datatype type)
    {
        return new Contiguous(type.Size(), type.getElementType());
    }

    private static Op layoutOp(Op op, Datatype type) throws MPIException
    {
        return new Op(new LayoutFunction(op.userFunction(), (MappedDatatype) type), op.commutes());
    }

    /* COLLECTIVE OPERATIONS */

    /**
     * Select the collective algorithm. It uses SELECT_AUTO to determine if
     * the selection should be manual (optionCollective) or automatic.
     * <p>
     *
     *
     * @param algTag collective identifier
     * @param proc number of processes
     * @param msize message size
     * @return algorithm identifier
     */
    /*
     * MPI-1.1 4.9.4: an operation that is not commutative is applied in the order of the ranks, which the algorithms of the
     * reductions do not keep (they combine in the order that suits the tree), so for it the root receives the
     * contributions one by one and combines them in order: the result is c0 op c1 op ... op c(size-1)
     */
    private void orderedReduce(Object sendbuf, int sendoffset, Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root, int me, int size) throws MPIException
    {
        if(me != root)
        {
            send(sendbuf,sendoffset,count,datatype,root,REDUCE_TAG,contextColls);
            return;
        }

        Object accumulated = null;

        for(int rank=0; rank<size; rank++)
        {
            Object contribution = SCRATCH.take(datatype,count);

            if(rank == me)
                System.arraycopy(sendbuf,sendoffset,contribution,0,count*datatype.Size());
            else
                recv(contribution,0,count,datatype,rank,REDUCE_TAG,contextColls);

            /* perform computes inout = in op inout, with the contributions of the lower ranks as in */
            if(accumulated != null)
            {
                op.perform(accumulated,0,contribution,0,count,datatype);
                SCRATCH.give(accumulated);
            }

            accumulated = contribution;
        }

        System.arraycopy(accumulated,0,recvbuf,recvoffset,count*datatype.Size());
        SCRATCH.give(accumulated);
    }

    /* The scan of an operation that is not commutative: each process combines the result of the previous one with its own contribution and passes it on */
    private void orderedScan(Object sendbuf, int sendoffset, Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        Object result = SCRATCH.take(datatype,count);

        System.arraycopy(sendbuf,sendoffset,result,0,count*datatype.Size());

        if(me > 0)
        {
            Object before = SCRATCH.take(datatype,count);

            recv(before,0,count,datatype,me-1,SCAN_TAG,contextColls);
            op.perform(before,0,result,0,count,datatype);
            SCRATCH.give(before);
        }

        System.arraycopy(result,0,recvbuf,recvoffset,count*datatype.Size());

        if(me < size-1)
            send(result,0,count,datatype,me+1,SCAN_TAG,contextColls);

        SCRATCH.give(result);
    }

    /* The reduce-scatter of an operation that is not commutative: an ordered reduce to rank 0, which then sends to each process its block */
    private void orderedReduceScatter(Object sendbuf, int sendoffset, Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        int total = MPIUtil.counts(0,size-1,recvcounts);
        Object whole = SCRATCH.take(datatype,total);

        orderedReduce(sendbuf,sendoffset,whole,0,total,datatype,op,0,me,size);

        if(me == 0)
        {
            for(int rank=1; rank<size; rank++)
                send(whole,MPIUtil.offset(0,rank,recvcounts,datatype.Size()),recvcounts[rank],datatype,rank,REDUCE_SCATTER_TAG,contextColls);

            System.arraycopy(whole,0,recvbuf,recvoffset,recvcounts[0]*datatype.Size());
        }
        else
            recv(recvbuf,recvoffset,recvcounts[me],datatype,0,REDUCE_SCATTER_TAG,contextColls);

        SCRATCH.give(whole);
    }

    /* True if the blocks of a collective with a count per process start at 0 and follow one another with no gaps, in the order of the ranks */
    private static boolean isPacked(int[] counts, int[] displs)
    {
        int position = 0;

        for(int rank=0; rank<counts.length; rank++)
        {
            if(displs[rank] != position)
                return false;

            position += counts[rank];
        }

        return true;
    }

    /* The displacements of blocks that follow one another from 0 */
    private static int[] packedDispls(int[] counts)
    {
        int[] packed = new int[counts.length];

        for(int rank=1; rank<counts.length; rank++)
            packed[rank] = packed[rank-1] + counts[rank-1];

        return packed;
    }

    /* The names of the keys of a collective in collectives.properties. They are built once because selectAlgorithm runs in every call of a collective */
    private static final class SelectionKeys
    {
        final String size;
        final String proc;
        final String cell11;
        final String cell12;
        final String cell21;
        final String cell22;

        SelectionKeys(String collective)
        {
            size = collective + "Size";
            proc = collective + "Proc";
            cell11 = collective + "11";
            cell12 = collective + "12";
            cell21 = collective + "21";
            cell22 = collective + "22";
        }
    }

    private static final SelectionKeys BCAST_KEYS = new SelectionKeys("bcast");
    private static final SelectionKeys GATHER_KEYS = new SelectionKeys("gather");
    private static final SelectionKeys SCATTER_KEYS = new SelectionKeys("scatter");
    private static final SelectionKeys GATHERV_KEYS = new SelectionKeys("gatherv");
    private static final SelectionKeys SCATTERV_KEYS = new SelectionKeys("scatterv");
    private static final SelectionKeys ALLGATHER_KEYS = new SelectionKeys("allgather");
    private static final SelectionKeys ALLGATHERV_KEYS = new SelectionKeys("allgatherv");
    private static final SelectionKeys ALLTOALL_KEYS = new SelectionKeys("alltoall");
    private static final SelectionKeys ALLTOALLV_KEYS = new SelectionKeys("alltoallv");
    private static final SelectionKeys REDUCE_KEYS = new SelectionKeys("reduce");
    private static final SelectionKeys ALLREDUCE_KEYS = new SelectionKeys("allreduce");
    private static final SelectionKeys REDUCE_SCATTER_KEYS = new SelectionKeys("reducescatter");
    private static final SelectionKeys SCAN_KEYS = new SelectionKeys("scan");
    private static final SelectionKeys BARRIER_KEYS = new SelectionKeys("barrier");

    private int selectAlgorithm(int algTag, int proc, int msize) throws MPIException
    {
        switch(algTag)
        {
            case BCAST_TAG:
                return select(optionBcast, BCAST_KEYS, proc, msize);
            case GATHER_TAG:
                return select(optionGather, GATHER_KEYS, proc, msize);
            case SCATTER_TAG:
                return select(optionScatter, SCATTER_KEYS, proc, msize);
            case GATHERV_TAG:
                return select(optionGatherv, GATHERV_KEYS, proc, msize);
            case SCATTERV_TAG:
                return select(optionScatterv, SCATTERV_KEYS, proc, msize);
            case ALLGATHER_TAG:
                return select(optionAllgather, ALLGATHER_KEYS, proc, msize);
            case ALLGATHERV_TAG:
                return select(optionAllgatherv, ALLGATHERV_KEYS, proc, msize);
            case ALLTOALL_TAG:
                return select(optionAlltoall, ALLTOALL_KEYS, proc, msize);
            case ALLTOALLV_TAG:
                return selectByProcesses(optionAlltoallv, ALLTOALLV_KEYS, proc);
            case REDUCE_TAG:
                return select(optionReduce, REDUCE_KEYS, proc, msize);
            case ALLREDUCE_TAG:
                return select(optionAllreduce, ALLREDUCE_KEYS, proc, msize);
            case REDUCE_SCATTER_TAG:
                return select(optionReducescatter, REDUCE_SCATTER_KEYS, proc, msize);
            case SCAN_TAG:
                return select(optionScan, SCAN_KEYS, proc, msize);
            case BARRIER_TAG:
                return selectByProcesses(optionBarrier, BARRIER_KEYS, proc);
            default:
                throw error(new MPIErrIntern("Incorrect CollectiveTag"));
        }
    }

    /* The algorithm of the table of the collective: the cells 11 and 12 are for the messages smaller than the size limit, 21 and 22 for the others, and 1x/2x are for fewer processes than the limit and x2 for the rest */
    private int select(int option, SelectionKeys keys, int proc, int msize)
    {
        if(!SELECT_AUTO)
            return option;

        boolean fewProcesses = proc < MPIUtil.getProp(properties, keys.proc, PROC_DEFAULT);

        if(msize < MPIUtil.getProp(properties, keys.size, SIZE_DEFAULT))
            return MPIUtil.getProp(properties, fewProcesses ? keys.cell11 : keys.cell12, option);

        return MPIUtil.getProp(properties, fewProcesses ? keys.cell21 : keys.cell22, option);
    }

    /* The collectives that do not depend on the size of the message (Barrier and Alltoallv) only have the cells 11 and 12 */
    private int selectByProcesses(int option, SelectionKeys keys, int proc)
    {
        if(!SELECT_AUTO)
            return option;

        return MPIUtil.getProp(properties, proc < MPIUtil.getProp(properties, keys.proc, PROC_DEFAULT) ? keys.cell11 : keys.cell12, option);
    }

    /* BARRIER */
    /**
     * A call to {@code Barrier} blocks the caller until all processes
     * in the group have called it. The call returns at any process only
     * after all group members have entered the call.
     *
     * This function can be used when a synchronization of all processes is needed.
     * <p>
     * Java binding of the MPI operation {@code MPI_BARRIER}.
     */
    public void Barrier() throws MPIException
    {
        checkComm("Barrier");
        int me = Rank();
        int size = Size();
        int option = selectAlgorithm(BARRIER_TAG,size,0);

        if(option == BTe_BARRIER && size != Integer.highestOneBit(size))
        {
            if(SELECT_AUTO)
                option = DUPLEX_BARRIER;
            else
                throw error(new MPIErrIntern("Nprocs in BT (Exotic) Barrier must be equal to 2^p"));
        }

        CollectiveLog.selected(BARRIER_TAG,option,me,size,0);

        if (option == DUPLEX_BARRIER)
            DuplexBarrier(size);
        else if (option == DUPLEX_BARRIER_OPT)
            DuplexBarrierOpt(me,size);
        else if (option == BT_BARRIER)
            BTBarrier(me,size);
        else if (option == BTe_BARRIER)
            BTeBarrier(me,size);
        else
            DuplexBarrierOpt(me,size);
    }

    /**
     * Duplex Barrier (Gather+Bcast)
     */
    private void DuplexBarrier(int size) throws MPIException
    {
        byte[] sbuf = new byte[1];
        byte[] rbuf = new byte[size];

        //------------------anti-bcast-------------------
        Gather(sbuf, 0, 1, MPI.BYTE, rbuf, 0, 1, MPI.BYTE, 0);
        //------------------bcast-------------------
        Bcast(sbuf, 0, 1, MPI.BYTE, 0);
    }

    /**
     * Duplex Barrier Optimized (nb1FGather+bFTBcast | MSTGather+MSTBcast)
     */
    private void DuplexBarrierOpt(int me, int size) throws MPIException
    {
        byte[] sbuf = new byte[1];
        byte[] rbuf = new byte[size];

        if(size<=32)
            nb1FTGather(sbuf, 0, 1, MPI.BYTE, rbuf, 0, 1, MPI.BYTE, 0, me , size);
        else
            MSTGather(sbuf, 0, 1, MPI.BYTE, rbuf, 0, 1, MPI.BYTE, 0 , 0, size-1, me, size);

        if(size<=8)
            bFTBcast(sbuf, 0, 1, MPI.BYTE, 0, me, size);
        else
            MSTBcast(sbuf, 0, MPI.BYTE, 1, 0, 0, size-1, me);
    }

    /**
     * BT Barrier
     */
    private void BTBarrier(int me, int size)throws MPIException
    {
        int y = Integer.highestOneBit(size);
        int rounds = 31-Integer.numberOfLeadingZeros(size); //floor(log2(size))

        byte[] buf = new byte[1];
        int count = 1;
        int offset = 0;

        if (me >= y)
        {
            send(buf, offset, count, MPI.BYTE, me-y, BARRIER_TAG, contextColls);
            recv(buf, offset, count, MPI.BYTE, me-y, BARRIER_TAG, contextColls);
        }
        else
        {
            if ( (size - y) > me)
                recv(buf,offset,count,MPI.BYTE,me+y,BARRIER_TAG, contextColls);

            int round = 0;
            int peer = 0;

            while (round < rounds)
            {
                peer = me ^ (1<<round++);
                send(buf, offset, count, MPI.BYTE, peer, BARRIER_TAG, contextColls);
                recv(buf, offset, count, MPI.BYTE, peer, BARRIER_TAG, contextColls);
            }

            if ( (size - y) > me)
                send(buf, offset, count, MPI.BYTE, me+y, BARRIER_TAG, contextColls);
        }
    }

    /**
     * BT (Exotic) Barrier
     */
    private void BTeBarrier(int me, int size) throws MPIException
    {
        int src,dst,mask;

        byte[] barrierMsg = new byte[1];
        mask = 0x1;
        Request recvRequest, sendRequest;

        while(mask < size)
        {
            dst = (me + mask) % size;
            src = (me - mask + size) % size;

            recvRequest = irecv(barrierMsg, 0, 1, MPI.BYTE, src, BARRIER_TAG, contextColls);
            sendRequest = isend(barrierMsg, 0, 1, MPI.BYTE, dst, BARRIER_TAG, contextColls);
            recvRequest.Wait();
            sendRequest.Wait();

            mask <<= 1;
        }
    }
    /* END BARRIER */

    /* BROADCAST */
    /**
     * Broadcast a message from the process with rank {@code root}
     * to all processes of the group, itself included. It is called
     * by all members of group using the same arguments. On return,
     * the contents of root's communication buffer have been copied to
     * all processes.
     * The type signature of count, datatype on any process must be equal
     * to the type signature of count, datatype at the root.
     * <p>
     *
     *
     * Java binding of the MPI operation {@code MPI_BCAST}.
     *
     * @param buf inout buffer array
     * @param offset initial offset in buffer
     * @param count number of items in buffer
     * @param datatype datatype of each item in buffer
     * @param root rank of broadcast root
     */
    public void Bcast(Object buf,
            int offset,
            int count,
            Datatype datatype,
            int root) throws MPIException
    {
        checkComm("Bcast");
        checkRoot("Bcast", root);
        if(datatype instanceof DerivedDatatype)
        {
            Staged staged = Rank() == root ? Staged.read(this, buf, offset, count, datatype) : Staged.write(this, buf, offset, count, datatype);

            Bcast(staged.array, staged.offset, count*datatype.Size(), staged.element, root);
            staged.land();
            return;
        }

        int me = Rank();
        int size = Size();
        //All processes have 'count' initialized (size they receive/send)
        int option = selectAlgorithm(BCAST_TAG,size,count);
        if((option==DUP_BCAST) && (count<size))
        {
            if(SELECT_AUTO)
                option=MST_BCAST;
            else
                throw error(new MPIErrIntern("Count in Dup_Bcast must be higher than the number of processes"));
        }

        CollectiveLog.selected(BCAST_TAG,option,me,size,count);

        if     (option==NB_BCAST) 	nbFTBcast(buf,offset,count,datatype,root,me,size);
        else if(option==MST_BCAST)	MSTBcast(buf,offset,datatype,count,root,0, size-1,me);
        else if(option==B_BCAST)	bFTBcast(buf,offset,count,datatype,root,me,size);
        else if(option==DUP_BCAST)	DuplexBcast(buf,offset,datatype, count, root,me,size);
        else if(option==FaT_BCAST)	FaTBcast(buf,offset,datatype,count,root,me,size);
        else 		              	MSTBcast(buf,offset,datatype,count,root,0, size-1,me);
    }

    /**
     * Blocking FT Broadcast
     */
    private void bFTBcast(Object buf,
            int offset,
            int count,
            Datatype datatype,
            int root, int me, int size) throws MPIException
    {
        int proc;
        if(me==root)
        {
            for(proc=0;proc<size;proc++)
            {
                if(proc!=root)
                    send(buf,offset,count,datatype,proc,BCAST_TAG,contextColls);
            }
        }
        else
            recv(buf,offset,count,datatype,root,BCAST_TAG,contextColls);
    }

    /**
     * Non-blocking FT Broadcast
     */
    private void nbFTBcast(Object buf,
            int offset,
            int count,
            Datatype datatype,
            int root, int me, int size) throws MPIException
    {
        int proc;
        Request req[] = new Request[size];

        //Root send to all processes
        if (me==root)
        {
            for (proc=0;proc<size;proc++)
            {
                if (proc!=root)
                    req[proc] = isend(buf,offset,count,datatype,proc,BCAST_TAG,contextColls);
            }
            for(proc=0;proc<size;proc++)
            {
                if(proc!=root)
                    req[proc].Wait();
            }
        }
        //The rest receive the message
        else
            recv(buf,offset,count,datatype,root,BCAST_TAG,contextColls);
    }

    /**
     * MST-Broadcast
     */
    private void MSTBcast(Object buf,
            int offset,
            Datatype datatype,
            int count,
            int root, int left, int right, int me) throws MPIException
    {
        int mid,dest;

        if (left==right) return;

        mid = (left+right)/2;

        if (root<=mid)
            dest = right;
        else
            dest = left;

        if (me == root) send(buf,offset,count,datatype,dest,BCAST_TAG,contextColls);
        if (me == dest) recv(buf,offset,count,datatype,root,BCAST_TAG,contextColls);

        if      ((me<=mid) && (root<=mid)) MSTBcast(buf,offset,datatype,count,root,left,mid,me);
        else if ((me<=mid) && (root>mid))  MSTBcast(buf,offset,datatype,count,dest,left,mid,me);
        else if ((me>mid)  && (root<=mid)) MSTBcast(buf,offset,datatype,count,dest,mid+1,right,me);
        else if ((me>mid)  && (root>mid))  MSTBcast(buf,offset,datatype,count,root,mid+1,right,me);
    }

    /**
     * SCATTER-ALLGATHER-Broadcast (DUPLEX)
     */
    private void DuplexBcast(Object buf,
            int offset,
            Datatype datatype,
            int count,
            int root, int me, int size) throws MPIException
    {
        int chunk = count/size;
        int rest  = count - chunk*size;
        int sendcount=0, recvcount=0;

        if(rest==0)
        {
            sendcount=chunk;
            recvcount = chunk;
            Object tmpbuf = SCRATCH.take(datatype,recvcount);
            MSTScatter(buf,offset,sendcount,datatype,tmpbuf,0,recvcount,datatype,root,0, size-1,me,size);

            if(size != Integer.highestOneBit(size))
            {
                this.nbFTAllgather(tmpbuf, 0, chunk, datatype, buf, offset, chunk, datatype, me, size);
            }
            else
            {
                this.nbBDEAllgather(tmpbuf, 0, chunk, datatype, buf, offset, chunk, datatype, 0, size-1, me);
            }

            SCRATCH.give(tmpbuf);
        }
        else
        {
            int[] displs = new int[size];
            int[] sendcounts = new int [size];
            /* Relative to offset, which is passed apart to the scatter and the allgather below */
            displs[0] = 0;
            for(int i=0; i<size; i++)
            {
                if(i<rest) sendcounts[i] = chunk+1;
                else 		sendcounts[i] = chunk;
                if(i>0) displs[i] = displs[i-1]+sendcounts[i-1];
            }

            Object tmpbuf = SCRATCH.take(datatype,sendcounts[me]);
            MSTScatterv(buf, offset, sendcounts, displs, datatype, tmpbuf, 0, sendcounts[me], datatype, root, 0, size-1, me,size);

            if(size != Integer.highestOneBit(size))
            {
                this.nbFTAllgatherv(tmpbuf, 0, sendcounts[me], datatype, buf, offset, sendcounts, displs, datatype, me, size);
            }
            else
            {
                this.nbBDEAllgatherv(tmpbuf, 0, sendcounts[me], datatype, buf, offset, sendcounts, displs, datatype, 0, size-1, me);
            }

            SCRATCH.give(tmpbuf);
        }
    }

    /**
     * FaT-Broadcast
     */
    private void FaTBcast(Object buf,
            int offset,
            Datatype datatype,
            int count,
            int root, int me, int size) throws MPIException
    {
        int span = 4;

        RecursiveTreeBcast(root,me,0,size,span,buf,offset,datatype,count);

    }

    private void RecursiveTreeBcast(int root, int me, int ini, int size, int span, Object buf, int offset, Datatype datatype, int count)
    {
        int i;
        Request myReq [] =null;

        if(root==me){
            myReq = new Request[span];
        }
        if(size<=span){
            if(root==me){
                for(i=ini; i<(ini+size); i++){
                    if (i!=me){
                        myReq[i-ini]=isend(buf, offset, count, datatype, i, BCAST_TAG+me, contextColls);
                    }
                }
                Request.Waitall(myReq);
            }
            else{
                recv(buf, offset, count, datatype, root, BCAST_TAG+root, contextColls);
            }
        }
        else
        {
            int qsize = size/span;
            int chunks[] = new int [span];
            int roots[]  = new int [span];
            int inis[]   = new int [span];
            int displ 	 = ini;
            int rest	 = size - span*qsize;
            int mychunk  = -1;
            for(i=0; i<span; i++){
                inis[i] = displ;
                chunks[i] = qsize;
                if(rest>0){
                    chunks[i]++;
                    rest--;
                }
                displ+=chunks[i];
                if((inis[i]<=me)&&(me<displ)){
                    mychunk = i;
                }
                if((inis[i]<=root)&&(root<displ)){
                    roots[i] = root;
                }
                else{
                    roots[i] = inis[i];
                }

            }

            if(me==root){
                for(i=0; i<span; i++){
                    if(root != roots[i]){
                        myReq[i]=isend(buf, offset, count, datatype, roots[i], BCAST_TAG+me, contextColls);
                    }
                }
                /* After all the sends have started: waiting for each one before the next would make the sub-trees wait for one another */
                Request.Waitall(myReq);
            }
            else{
                if((me==roots[mychunk])&&(roots[mychunk]!=root)){
                        recv(buf, offset, count, datatype, root, BCAST_TAG+root, contextColls);
                }

            }
            RecursiveTreeBcast(roots[mychunk],me,inis[mychunk],chunks[mychunk],span,buf, offset, datatype, count);
        }
    }
    /* END BROADCAST */

    /* GATHER */
    /**
     * Each process (root process included) sends the contents of its send buffer to the
     * root process, which receives these contents in its recvbuf. The messages are
     * concatenated in rank order.
     * The type signature of sendcount, sendtype on any process must be equal to the type signature of recvcounts,
     * recvtype at the root.

     * <p>
     * Java binding of the MPI operation {@code MPI_GATHER}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send
     * @param sendtype datatype of each item in send buffer
     * @param recvbuf receive buffer array (significant only at root)
     * @param recvoffset initial offset in receive buffer (significant only at root)
     * @param recvcount number of items to receive from each process
     * @param recvtype datatype of each item in receive buffer
     * @param root rank of receiving process
     */
    public void Gather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root) throws MPIException
    {
        checkComm("Gather");
        checkRoot("Gather", root);
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, sendcount, sendtype);
            Staged received = Staged.write(this, recvbuf, recvoffset, Rank() == root ? recvcount*Size() : 0, recvtype);

            Gather(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, recvcount*recvtype.Size(), received.element, root);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();

        // All processes send sendcount elements to root
        int option = selectAlgorithm(GATHER_TAG,size,sendcount);

        CollectiveLog.selected(GATHER_TAG,option,me,size,sendcount);

        if(option==MST_GATHER)
            MSTGather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,0, size-1,me,size);
        else if(option==NB1_GATHER)
            nb1FTGather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
        else if(option==B_GATHER)
            bFTGather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
        else if(option==NB_GATHER)
            nbFTGather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
        else
            nbFTGather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
    }

    /**
     * Blocking FT Gather
     */
    private void bFTGather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        int rcount = -1, roffset = -1, soffset = -1, scount = -1;

        if (me!=root)
            send(sendbuf, sendoffset, sendcount, sendtype, root, GATHER_TAG + me, contextColls);
        else
        {
            scount = sendcount;
            soffset = sendoffset;

            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    recv(recvbuf, recvoffset, recvcount, recvtype, i, GATHER_TAG + i, contextColls);
                else
                {
                    roffset = recvoffset;
                    rcount = recvcount;
                }
                recvoffset += recvcount;
            }
            if (rcount != scount)
                throw error(new MPIErrIntern("bFTGather: rcount is not equal to scount, this should never happen..."));

            System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());
        }
    }

    /**
     * Non-Blocking FT Gather version 1
     */
    private void nb1FTGather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        int rcount = -1, roffset = -1, soffset = -1, scount = -1;
        Request rreq[] = new Request[size];

        if (me!=root)
            send(sendbuf, sendoffset, sendcount, sendtype, root, GATHER_TAG + me, contextColls);
        else
        {
            scount = sendcount;
            soffset = sendoffset;

            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    rreq[i] = irecv(recvbuf, recvoffset, recvcount, recvtype, i, GATHER_TAG + i, contextColls);
                else
                {
                    roffset = recvoffset;
                    rcount = recvcount;
                }
                recvoffset += recvcount;
            }

            if (rcount != scount)
                throw error(new MPIErrIntern("nb1FTGather: rcount is not equal to scount, this should never happen..."));

            System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());

            for(int i=0;i<size;i++)
            {
                if(i!=root)
                    rreq[i].Wait();
            }
        }
    }

    /**
     * MST-Gather
     */
    private void MSTGather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int left, int right, int me, int size)throws MPIException
    {
        if(me==root)
        {
            if (sendcount != recvcount)
                throw error(new MPIErrIntern("MSTGather: recvcount is not equal to sendcount, this should never happen..."));

            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me);
        }
        else
        {
            Object tmpbuf = SCRATCH.take(sendtype,sendcount*size);
            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,tmpbuf,0,recvcount,recvtype,root,left,right,me);
            SCRATCH.give(tmpbuf);
        }
    }

    /**
     * Auxiliary MST-Gather
     */
    private void MSTGather2(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int left, int right, int me) throws MPIException
    {
        int mid;
        int srce = -1;

        if(left==right)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,(recvoffset+(left*sendcount)),recvcount*recvtype.Size());
            return;
        }
        mid = (left+right)/2;
        if(root<=mid) srce = right;
        else          srce = left;

        if ((me<=mid) && (root<=mid))
            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,mid,me);
        else if ((me<=mid) && (root>mid))
            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype, srce,left,mid,me);
        else if ((me>mid)  && (root<=mid))
            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,srce,mid+1,right,me);
        else if ((me>mid)  && (root>mid))
            MSTGather2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,mid+1,right,me);

        if(root<=mid)
        {
            if(me==srce)
                send(recvbuf,recvoffset+((mid+1)*sendcount),(right-mid)*sendcount,recvtype,root,GATHER_TAG,contextColls);
            if (me == root)
                recv(recvbuf, recvoffset+((mid+1)*sendcount),(right-mid)*sendcount,recvtype,srce,GATHER_TAG,contextColls);
        }
        else
        {
            if (me == srce)
                send(recvbuf, recvoffset+(left*sendcount),(mid-left+1)*sendcount,recvtype,root,GATHER_TAG,contextColls);
            //x_left:mid
            if (me == root)
                recv(recvbuf, recvoffset+(left*sendcount),(mid-left+1)*sendcount,recvtype,srce,GATHER_TAG,contextColls);
            //x_left:mid
        }
    }

    /**
     * Non-Blocking FT Gather
     */
    private void nbFTGather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        int rcount = -1, roffset = -1, soffset = -1, scount = -1;
        Request req = null;

        if (root != me)
            req = isend(sendbuf, sendoffset, sendcount, sendtype, root, GATHER_TAG + me, contextColls);
        else
        {
            scount = sendcount;
            soffset = sendoffset;
        }

        if (root == me)
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    recv(recvbuf, recvoffset, recvcount, recvtype, i, GATHER_TAG + i, contextColls);
                else
                {
                    roffset = recvoffset;
                    rcount = recvcount;
                }
                recvoffset += recvcount;
            }
        }
        if (rcount != scount)
            throw error(new MPIErrIntern("nbFTGather: rcount is not equal to scount, this should never happen..."));

        if (root == me)
            System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());
        else
            req.Wait();
    }
    /* END GATHER */

    /* GATHERV */
    /**
     * Extend the functionality of {@code Gather} by allowing varying
     * counts of data from each process. It also allows more flexibility as to where
     * the data is placed on the root, by providing the new argument, displs.
     * Messages are placed in the receive buffer of the root process in rank order.
     * <p>
     * Java binding of the MPI operation {@code MPI_GATHERV}.
     * <p>
     * The size of arrays {@code recvcounts} and {@code displs} should be the
     * size of the group.  Entry <em>i</em> of {@code displs} specifies the
     * displacement relative to element {@code recvoffset} of {@code recvbuf}
     * at which to place incoming data. {@code sendtype} and {@code  recvtype }
     * must be the same.
     * <p>
     * Note that if recvtype is a derived data type, elements of displs are in units of
     * the derived type extent, (unlike recvoffset, which is a direct index into the
     * buffer array).
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send
     * @param sendtype datatype of each item in send buffer
     * @param recvbuf receive buffer array (significant only at root)
     * @param recvoffset initial offset in receive buffer (significant only at root)
     * @param recvcounts number of elements received from each process (significant only at root)
     * @param displs displacements at which to place incoming data from each process (significant only at root)
     * @param recvtype datatype of each item in receive buffer (significant only at root)
     * @param root rank of receiving process
     */
    public void Gatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,
            int root) throws MPIException
    {
        checkComm("Gatherv");
        checkRoot("Gatherv", root);
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            boolean atRoot = Rank() == root;
            Staged sent = Staged.read(this, sendbuf, sendoffset, sendcount, sendtype);
            Staged received = atRoot ? Staged.writeBlocks(this, recvbuf, recvoffset, recvcounts, displs, recvtype) : Staged.unused(recvbuf, recvoffset, recvcounts, displs, recvtype);

            Gatherv(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, received.counts, received.displs, received.element, root);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();
        int selectionCount = MPIUtil.mean(recvcounts,size);
        int option = selectAlgorithm(GATHERV_TAG,size,selectionCount);

        CollectiveLog.selected(GATHERV_TAG,option,me,size,selectionCount);

        if(option==MST_GATHERV)
            MSTGatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,0,size-1,me,size);
        else if(option==NB1_GATHERV)
            nb1FTGatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,me,size);
        else if(option==B_GATHERV)
            bFTGatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,me,size);
        else if(option==NB_GATHERV)
            nbFTGatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,me,size);
        else
            nbFTGatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,me,size);
    }

    /**
     * Blocking FT Gatherv
     */
    private void bFTGatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,
            int root, int me, int size)throws MPIException
    {
        if (me!=root)
            send(sendbuf, sendoffset, sendcount, sendtype, root, GATHERV_TAG + me, contextColls);
        else
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    recv(recvbuf, recvoffset+displs[i], recvcounts[i], recvtype, i, GATHERV_TAG + i, contextColls);
            }
        }
        if (root == me)
            System.arraycopy(sendbuf, sendoffset, recvbuf,recvoffset+displs[me], recvcounts[me]*recvtype.Size());
    }

    /**
     * Non-Blocking 1 FT Gatherv
     */
    private void nb1FTGatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,
            int root, int me, int size)throws MPIException
    {
        Request rreq[] = new Request[size];

        if (me!=root)
            send(sendbuf, sendoffset, sendcount, sendtype, root, GATHERV_TAG + me, contextColls);
        else
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    rreq[i] = irecv(recvbuf, recvoffset+displs[i], recvcounts[i], recvtype, i,  GATHERV_TAG + i, contextColls);
            }
        }

        if (root == me)
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset+displs[me], recvcounts[me]*recvtype.Size());

            for(int i=0;i<size;i++)
            {
                if(i!=root)
                    rreq[i].Wait();
            }
        }
    }

    /**
     * MST-Gatherv
     */
       private void MSTGatherv(Object sendbuf,
            int sendoffset,
               int sendcount,
               Datatype sendtype,
               Object recvbuf,
               int recvoffset,
               int[] recvcounts,
               int[] displs,
               Datatype recvtype,
               int root, int left, int right, int me, int size) throws MPIException
       {
        /*
         * The tree sends ranges of consecutive blocks, so it needs them to follow one another from 0: otherwise the blocks are
         * gathered in order in a temporary buffer and the root puts them where the displacements say
         */
        if(!isPacked(recvcounts, displs))
        {
            int[] packed = packedDispls(recvcounts);
            Object tmpbuf = SCRATCH.take(recvtype,MPIUtil.counts(0,size-1,recvcounts));

            MSTGatherv(sendbuf,sendoffset,sendcount,sendtype,tmpbuf,0,recvcounts,packed,recvtype,root,left,right,me,size);

            if(me==root)
                for(int rank=0; rank<size; rank++)
                    System.arraycopy(tmpbuf,packed[rank],recvbuf,recvoffset+displs[rank],recvcounts[rank]*recvtype.Size());

            SCRATCH.give(tmpbuf);
            return;
        }

                if(me==root)
                {
       //                 if (sendcount != recvcount)
       //                         throw error(new MPIErrIntern("MSTGather: recvcount is not equal to sendcount, this should never happen..."));

                        MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,left,right,me);
                }
                else
                {
                        Object tmpbuf = SCRATCH.take(sendtype,MPIUtil.counts(0,size-1,recvcounts));//counts goes to <=size-1
                        MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,tmpbuf,0,recvcounts,displs,recvtype,root,left,right,me);
                        SCRATCH.give(tmpbuf);
                }
        }

        /**
         * Auxiliary MST-Gather
         */
    private void MSTGatherv2(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,
            int root, int left, int right, int me) throws MPIException
    {
        int mid;
        int srce = -1;

        if(left==right)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+displs[left],recvcounts[left]*recvtype.Size());
            return;
        }
        mid = (left+right)/2;
        if(root<=mid) srce = right;
        else          srce = left;

        if ((me<=mid) && (root<=mid))
            MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,left,mid,me);
        else if ((me<=mid) && (root>mid))
            MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,srce,left,mid,me);
        else if ((me>mid)  && (root<=mid))
            MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,srce,mid+1,right,me);
        else if ((me>mid)  && (root>mid))
            MSTGatherv2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,root,mid+1,right,me);

        if(root<=mid)
        {
            if(me==srce)
                send(recvbuf,recvoffset+displs[mid+1],MPIUtil.counts(mid+1,right,recvcounts),recvtype,root,GATHERV_TAG,contextColls);
            if(me==root)
                recv(recvbuf,recvoffset+displs[mid+1],MPIUtil.counts(mid+1,right,recvcounts),recvtype,srce,GATHERV_TAG,contextColls);
        }
        else
        {
            if (me==srce)
                send(recvbuf,recvoffset+displs[left],MPIUtil.counts(left,mid,recvcounts),recvtype,root,GATHERV_TAG,contextColls);
            //x_left:mid
            if (me==root)
                recv(recvbuf,recvoffset+displs[left],MPIUtil.counts(left,mid,recvcounts),recvtype,srce,GATHERV_TAG,contextColls);
            //x_left:mid
        }
    }

    /**
     * Non-Blocking FT Gather
     */
    private void nbFTGatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        int rcount = -1, roffset = -1;
        Request req = null;

        if (root != me)
            req = isend(sendbuf, sendoffset, sendcount, sendtype, root, GATHERV_TAG + me, contextColls);
        else
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    recv(recvbuf, recvoffset + displs[i], recvcounts[i], recvtype, i, GATHERV_TAG + i, contextColls);
                else
                {
                    roffset = recvoffset + displs[i];
                    rcount = recvcounts[i];
                }
            }
        }

        if (root == me)
        {
            if (rcount != sendcount)
                throw error(new MPIErrIntern("nbFTGatherv: rcount is not equal to sendcount, this should never happen..."));

            System.arraycopy(sendbuf, sendoffset, recvbuf, roffset, rcount*recvtype.Size());
        }
        else
            req.Wait();
    }
    /* END GATHERV */

    /* SCATTER */
    /**
     * Inverse of the operation {@code Gather}. It is similar to {@code Bcast}
     * but any process receives different data. The root sends a message which is split into
     * n equal segments and the ith segment is received by the ith process in the group.
     * The type signature associated with sendcount, sendtype at the root must be equal
     * to the type signature associated with recvcount, recvtype at all processes.
     * The argument root must have identical values on all processes.
     * <p>
     * Java binding of the MPI operation {@code MPI_SCATTER}.
     *
     * @param sendbuf send buffer array (significant only at root)
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send to each process (significant only at root
     * @param sendtype datatype of each item in send buffer (significant only at root)
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcount number of items to receive
     * @param recvtype datatype of each item in receive buffer
     * @param root rank of sending process
     */
    public void Scatter(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root) throws MPIException
    {
        checkComm("Scatter");
        checkRoot("Scatter", root);
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, Rank() == root ? sendcount*Size() : 0, sendtype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcount, recvtype);

            Scatter(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, recvcount*recvtype.Size(), received.element, root);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();
        //all processes receive recvcount elements
        int option = selectAlgorithm(SCATTER_TAG,size,recvcount);

        CollectiveLog.selected(SCATTER_TAG,option,me,size,recvcount);

        if(option==MST_SCATTER)
            MSTScatter(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,0, size-1,me,size);
        else if(option==NB_SCATTER)
            nbFTScatter(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
        else
            nbFTScatter(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,me,size);
    }

    /**
     * MST-Scatter
     */
    private void MSTScatter(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int left, int right, int me, int size)throws MPIException
    {
        if(me==root)
        {
            if (sendcount != recvcount)
                throw error(new MPIErrIntern("MSTScatter: recvcount is not equal to sendcount, this should never happen..."));

            MSTScatter2(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me);
        }
        else
        {
            Object tmpbuf = SCRATCH.take(recvtype,recvcount*size);
            MSTScatter2(tmpbuf,0,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me);
            SCRATCH.give(tmpbuf);
        }
    }

    /**
     * Auxiliary MST-Scatter
     */
    private void MSTScatter2(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int left, int right, int me) throws MPIException
    {
        int mid;
        int dest = -1;

        if(left==right)
        {
            System.arraycopy(sendbuf, sendoffset+(recvcount*me), recvbuf, recvoffset, recvcount*recvtype.Size());
            return;
        }
        mid = (left+right)/2;
        if(root<=mid) dest = right;
        else          dest = left;

        if(root<=mid)
        {
            if(me==root)
                send(sendbuf,sendoffset+(mid+1)*recvcount,recvcount*(right-mid),sendtype,dest,SCATTER_TAG,contextColls);
            if(me==dest)
                recv(sendbuf,sendoffset+(mid+1)*recvcount,recvcount*(right-mid),sendtype,root,SCATTER_TAG,contextColls);
        }
        else{
            if(me==root)
                send(sendbuf,sendoffset+left*recvcount,recvcount*(mid-left+1),sendtype,dest,SCATTER_TAG,contextColls);
            if(me==dest)
                recv(sendbuf,sendoffset+left*recvcount,recvcount*(mid-left+1),sendtype,root,SCATTER_TAG,contextColls);
        }
        if((me<=mid) && (root<=mid))
            MSTScatter2(sendbuf,sendoffset,recvcount,recvtype,recvbuf,recvoffset,recvcount,recvtype,root,left,mid,me);
        else if ((me<=mid) && (root>mid))
            MSTScatter2(sendbuf,sendoffset,recvcount,recvtype,recvbuf,recvoffset,recvcount,recvtype,dest,left,mid,me);
        else if ((me>mid)  && (root<=mid))
            MSTScatter2(sendbuf,sendoffset,recvcount,recvtype,recvbuf,recvoffset,recvcount,recvtype,dest,mid+1,right,me);
        else if ((me>mid)  && (root>mid))
            MSTScatter2(sendbuf,sendoffset,recvcount,recvtype,recvbuf,recvoffset,recvcount,recvtype,root,mid+1,right,me);
    }

    /**
     * Non-Blocking FT Scatter
     */
    private void nbFTScatter(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        Request[] reqs = new Request[size];
        int soffset = -1, scount = -1;

        if (root == me)
        {
            for (int i = 0; i < size; i++)
            {
                if (root != i)
                    reqs[i] = isend(sendbuf, sendoffset, sendcount, sendtype, i, SCATTER_TAG+i, contextColls);

                else
                {
                    soffset = sendoffset;
                    scount = sendcount;
                }
                sendoffset += sendcount;
            }
        }

        if (root != me)
            recv(recvbuf, recvoffset, recvcount, recvtype, root, SCATTER_TAG+me, contextColls);
        else
        {
            if (scount != recvcount)
                throw error(new MPIErrIntern("nbFTScatter: recvcount is not equal to scount, this should never happen..."));

            System.arraycopy(sendbuf, soffset, recvbuf, recvoffset, recvcount*recvtype.Size());
        }

        if (root == me)
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    reqs[i].Wait();
            }
        }
    }
    /* END SCATTER */

    /* SCATTERV */
    /**
     * Inverse of the operation {@code Gatherv}. It extends the operation
     * {@code Scatter} by allowing sending different MPIUtil.counts of data to each process,
     * since sendcount is now an array. It also allows more flexibility as to where
     * the data is taken from on the root, by providing the new argument, displs.
     * The type signature implied by sendcount[i], sendtype at the root must be equal to
     * the type signature implied by recvcount, recvtype at process i.
     * <p>
     * Java binding of the MPI operation {@code MPI_SCATTERV}.
     *
     * @param sendbuf send buffer array (significant only at root)
     * @param sendoffset initial offset in send buffer
     * @param sendcounts number of items to send to each process
     * @param displs displacements from which to take outgoing data to each process
     * @param sendtype datatype of each item in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcount number of items to receive
     * @param recvtype datatype of each item in receive buffer
     * @param root rank of sending process
     */
    public void Scatterv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] displs,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root) throws MPIException
    {
        checkComm("Scatterv");
        checkRoot("Scatterv", root);
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            boolean atRoot = Rank() == root;
            Staged sent = atRoot ? Staged.readBlocks(this, sendbuf, sendoffset, sendcounts, displs, sendtype) : Staged.unused(sendbuf, sendoffset, sendcounts, displs, sendtype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcount, recvtype);

            Scatterv(sent.array, sent.offset, sent.counts, sent.displs, sent.element, received.array, received.offset, recvcount*recvtype.Size(), received.element, root);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();
        int selectionCount = MPIUtil.mean(sendcounts,size);
        int option = selectAlgorithm(SCATTERV_TAG,size,selectionCount);

        CollectiveLog.selected(SCATTERV_TAG,option,me,size,selectionCount);

        if(option==MST_SCATTERV)
            MSTScatterv(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,0,size-1,me,size);
        else if(option==NB_SCATTERV)
            nbFTScatterv(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount, recvtype,root,me,size);
        else
            nbFTScatterv(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount, recvtype,root,me,size);
    }

    /**
     * MST-Scatterv
     */
    private void MSTScatterv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] displs,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int left, int right, int me, int size) throws MPIException
    {
        /*
         * The tree sends ranges of consecutive blocks, so it needs them to follow one another from 0: otherwise the root
         * puts them in order in a temporary buffer first
         */
        if(!isPacked(sendcounts, displs))
        {
            int[] packed = packedDispls(sendcounts);
            Object source = sendbuf;
            int sourceOffset = sendoffset;

            if(me==root)
            {
                source = SCRATCH.take(sendtype,MPIUtil.counts(0,size-1,sendcounts));
                sourceOffset = 0;

                for(int rank=0; rank<size; rank++)
                    System.arraycopy(sendbuf,sendoffset+displs[rank],source,packed[rank],sendcounts[rank]*sendtype.Size());
            }

            MSTScatterv(source,sourceOffset,sendcounts,packed,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me,size);

            if(me==root)
                SCRATCH.give(source);

            return;
        }

        if(me==root)
                {
                 //       if (sendcount != recvcount)
                 //               throw error(new MPIErrIntern("MSTScatter: recvcount is not equal to sendcount, this should never happen..."));

                        MSTScatterv2(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me);
                }
                else
                {
                        Object tmpbuf = SCRATCH.take(recvtype,MPIUtil.counts(0,size-1,sendcounts));//counts goes to <=size-1
                        MSTScatterv2(tmpbuf,0,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,right,me);
                        SCRATCH.give(tmpbuf);
                }
    }


        private void MSTScatterv2(Object sendbuf,
                        int sendoffset,
                        int[] sendcounts,
                        int[] displs,
                        Datatype sendtype,
                        Object recvbuf,
                        int recvoffset,
                        int recvcount,
                        Datatype recvtype,
                        int root, int left, int right, int me) throws MPIException
    {
        int mid;
        int dest = -1;

        if(left==right)
        {
            System.arraycopy(sendbuf, sendoffset+displs[me], recvbuf, recvoffset,recvcount*recvtype.Size());
            return;
        }
        mid = (left+right)/2;
        if(root<=mid) dest = right;
        else          dest = left;

        if(root<=mid)
        {
            if(me==root)
                send(sendbuf,sendoffset+displs[mid+1],MPIUtil.counts(mid+1,right,sendcounts),sendtype,dest,SCATTERV_TAG,contextColls);
            if(me==dest)
                recv(sendbuf,sendoffset+displs[mid+1],MPIUtil.counts(mid+1,right,sendcounts),sendtype,root,SCATTERV_TAG,contextColls);
        }
        else
        {
            if(me==root)
                send(sendbuf,sendoffset+displs[left],MPIUtil.counts(left,mid,sendcounts),sendtype,dest,SCATTERV_TAG,contextColls);
            if(me==dest)
                recv(sendbuf,sendoffset+displs[left],MPIUtil.counts(left,mid,sendcounts),sendtype,root,SCATTERV_TAG,contextColls);
        }
        if((me<=mid) && (root<=mid))
            MSTScatterv2(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,left,mid,me);
        else if ((me<=mid) && (root>mid))
            MSTScatterv2(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,dest,left,mid,me);
        else if ((me>mid)  && (root<=mid))
            MSTScatterv2(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,dest,mid+1,right,me);
        else if ((me>mid)  && (root>mid))
            MSTScatterv2(sendbuf,sendoffset,sendcounts,displs,sendtype,recvbuf,recvoffset,recvcount,recvtype,root,mid+1,right,me);
    }

    /**
     * Non-Blocking FT Scatterv
     */
    private void nbFTScatterv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] displs,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype,
            int root, int me, int size) throws MPIException
    {
        Request[] reqs = new Request[size];
        int soffset = -1, scount = -1;

        if (root == me)
        {
            for (int i = 0; i < size; i++)
            {
                if (root != i)
                    reqs[i] = isend(sendbuf, sendoffset + displs[i], sendcounts[i], sendtype, i, SCATTERV_TAG+i, contextColls);
                else
                {
                    soffset = sendoffset + displs[i];
                    scount = sendcounts[i];
                }
            }
        }

        if (root != me)
            recv(recvbuf, recvoffset, recvcount, recvtype, root, SCATTERV_TAG+me, contextColls);
        else
        {
            if (scount != recvcount)
                throw error(new MPIErrIntern("nbFTScatterv: recvcount is not equal to scount, this should never happen..."));

            System.arraycopy(sendbuf, soffset, recvbuf, recvoffset, recvcount*recvtype.Size());
        }

        if (root == me)
        {
            for (int i = 0; i < size; i++)
            {
                if (i != root)
                    reqs[i].Wait();
            }
        }
    }
    /* END SCATTERV */

    /* ALLGATHER */
    /**
     * Similar to {@code Gather}, but all processes receive the result. The block
     * of data sent from the process jth is received by every process and placed in the
     * jth block of the buffer recvbuf.
     * The type signature associated with sendcount, sendtype, at a process must
     * be equal to the type signature associated with recvcount, recvtype at any other process.
     * <p>
     * Java binding of the MPI operation {@code MPI_ALLGATHER}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send
     * @param sendtype datatype of each item in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcount number of items to receive from each process
     * @param recvtype datatype of each item in receive buffer
     */
    public void Allgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype) throws MPIException
    {
        checkComm("Allgather");
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, sendcount, sendtype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcount*Size(), recvtype);

            Allgather(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, recvcount*recvtype.Size(), received.element);
            received.land();
            return;
        }

        int me   = Rank();
        int size = Size();
        int option = selectAlgorithm(ALLGATHER_TAG,size,sendcount);

        if((option==NB_BDE_ALLGATHER || option==BTe_ALLGATHER) && (size != Integer.highestOneBit(size)))
        {
            if(SELECT_AUTO)
                option = NB_ALLGATHER;
            else
                throw error(new MPIErrIntern("Nprocs in BDE Allgather/BT (Exotic) Allgather must be equal to 2^p"));
        }

        CollectiveLog.selected(ALLGATHER_TAG,option,me,size,sendcount);

        if (option == NB_BDE_ALLGATHER)
            nbBDEAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,0,size-1,me);
        else if (option == B_BKT_ALLGATHER)
            bBKTAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if (option == DUPLEX_ALLGATHER)
        {
            Gather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,0);
            Bcast(recvbuf,recvoffset,recvcount*size,recvtype,0);
        }
        else if (option == NB_BKT_ALLGATHER)
            nbBKTAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if (option == NB_ALLGATHER)
            nbFTAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if (option == BTe_ALLGATHER)
            BTeAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else
            nbFTAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
    }

    /**
     * Non-Blocking BDE Allgather
     */
    private void nbBDEAllgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int left, int right, int me) throws MPIException
    {
        int partner = -1;
        Request req;

        if (left == right)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+(me*sendcount), recvcount*recvtype.Size());
            return;
        }
        int size = right-left+1;
        int mid  = (left+right)/2;

        if(me<=mid) partner = me +(size/2);
        else        partner = me -(size/2);

        if (me<=mid)
            nbBDEAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,left,mid,me);
        else
            nbBDEAllgather(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,mid+1,right,me);

        if(me<=mid)
        {
            req = isend(recvbuf,recvoffset+(left*sendcount),recvcount*(mid-left+1),recvtype,partner,ALLGATHER_TAG, contextColls);
            req.Wait();
            recv(recvbuf,recvoffset+((mid+1)*sendcount),recvcount*(right-mid),recvtype,partner,ALLGATHER_TAG, contextColls);
        }
        else
        {
            recv(recvbuf,recvoffset+(left*sendcount),recvcount*(mid-left+1),recvtype,partner,ALLGATHER_TAG,contextColls);
            send(recvbuf,recvoffset+((mid+1)*sendcount),(right-mid)*recvcount,recvtype,partner,ALLGATHER_TAG,contextColls);
        }
    }

    /**
     * Blocking BKT-Allgather
     */
    private void bBKTAllgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(recvbuf))
        {
            nbBKTAllgather(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcount, recvtype, me, size);
            return;
        }

        int prev = (me - 1 + size) % size;
        int next = (me + 1) % size;
        int curi = me;

        System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+(me*recvcount),recvcount*recvtype.Size());

        /* In every step the receive is posted before the send, so that no process waits in a send while its neighbours do the same */
        for(int i=0;i<(size-1);i++)
        {
            int following = (curi - 1 + size) % size;
            Request receive = irecv(recvbuf,recvoffset+(following*recvcount),recvcount,recvtype,prev,ALLGATHER_TAG,contextColls);

            send(recvbuf,recvoffset+(curi*recvcount),recvcount,recvtype,next,ALLGATHER_TAG,contextColls);
            receive.Wait();
            curi = following;
        }
    }

    /**
     * Non-Blocking BKT Allgather
     */
    private void nbBKTAllgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        int prev = me-1;
        int next = me+1;
        int curi = me;

        if (prev<0)
            prev = size-1;

        if (next==size)
            next = 0;

        Request req;
        System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+(me*sendcount),recvcount*recvtype.Size());

        for(int i=0;i<(size-1);i++)
        {
            req=isend(recvbuf,recvoffset+(curi*sendcount),recvcount,recvtype,next,ALLGATHER_TAG,contextColls);
            curi = curi-1;
            if(curi<0)
                curi = size-1;
            recv(recvbuf,recvoffset+(curi*sendcount),recvcount,recvtype,prev,ALLGATHER_TAG,contextColls);
            req.Wait();
        }
    }

    /**
     * Non-Blocking FT Allgather
     */
    private void nbFTAllgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        Request req[] = new Request[size];
        int rcount = -1, roffset = -1;

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                req[i] = isend(sendbuf, sendoffset, sendcount, sendtype, i, ALLGATHER_TAG + i + me, contextColls);
        }

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                recv(recvbuf, recvoffset, recvcount, recvtype, i, ALLGATHER_TAG + me + i, contextColls);
            else
            {
                rcount = recvcount;
                roffset = recvoffset;
            }
            recvoffset += recvcount;
        }

        System.arraycopy(sendbuf, sendoffset, recvbuf, roffset, rcount*recvtype.Size());

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                req[i].Wait();
        }
    }

    /**
     * BT (Exotic) Allgather
     */
    private void BTeAllgather(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        int pof2 = 1;

        while (pof2 < size)
            pof2 *= 2;

        if (pof2 == size)
            pof2 = 1;
        else
            pof2 = 0;

        System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset + recvcount*me, recvcount*recvtype.Size());

        int curr_cnt = recvcount;
        int mask = 0x1;
        int i = 0, dst ;
        int dst_tree_root, my_tree_root;
        int send_offset, recv_offset;
        int last_recv_cnt;
        Request recvRequest, sendRequest;
        Status status;
        boolean blockingSend = primitives(recvbuf);

        while(mask < size)
        {
            dst = me ^ mask;
            dst_tree_root = dst >> i;
            dst_tree_root <<= i;
            my_tree_root = me >> i;
            my_tree_root <<= i;

            send_offset = recvoffset + my_tree_root * recvcount;
            recv_offset = recvoffset + dst_tree_root * recvcount;

            // The receive first and then a blocking send, as in BTeAllreduce, unless the buffer holds objects (see primitives)
            recvRequest = irecv(recvbuf, recv_offset, recvcount*mask, recvtype, dst, ALLGATHER_TAG, contextColls);

            if(blockingSend)
            {
                send(recvbuf, send_offset, curr_cnt, recvtype, dst, ALLGATHER_TAG, contextColls);
                status = recvRequest.Wait();
            }
            else
            {
                sendRequest = isend(recvbuf, send_offset, curr_cnt, recvtype, dst, ALLGATHER_TAG, contextColls);
                status = recvRequest.Wait();
                sendRequest.Wait();
            }

            last_recv_cnt = status.Get_count(recvtype);
            curr_cnt += last_recv_cnt;

            mask <<= 1;
            i++;
        }
    }
    /* END ALLGATHER */

    /* ALLGATHERV */
    /**
     * Similar to {@code Gatherv}, but all processes receive the result.
     * The block of data sent from jth process is received by every process and placed
     * in the jth block of the buffer recvbuf. These blocks need not all be the same size.
     * The type signature associated with sendcount, sendtype, at process j must be
     * equal to the type signature associated with recvcounts[j], recvtype at any other process.
     * <p>
     * Java binding of the MPI operation {@code MPI_ALLGATHERV}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send
     * @param sendtype datatype of each item in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcounts number of received elements from each process
     * @param displs displacements at which to place incoming data
     * @param recvtype datatype of each item in receive buffer
     */
    public void Allgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype) throws MPIException
    {
        checkComm("Allgatherv");
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, sendcount, sendtype);
            Staged received = Staged.writeBlocks(this, recvbuf, recvoffset, recvcounts, displs, recvtype);

            Allgatherv(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, received.counts, received.displs, received.element);
            received.land();
            return;
        }

        int me   = Rank();
        int size = Size();

        /*
         * Most of the algorithms send ranges of consecutive blocks, so they need the blocks to follow one another from 0:
         * otherwise they gather in order in a temporary buffer and each process puts the blocks where the displacements say
         */
        if(!isPacked(recvcounts, displs))
        {
            int[] packed = packedDispls(recvcounts);
            Object tmpbuf = SCRATCH.take(recvtype,MPIUtil.counts(0,size-1,recvcounts));

            Allgatherv(sendbuf,sendoffset,sendcount,sendtype,tmpbuf,0,recvcounts,packed,recvtype);

            for(int rank=0; rank<size; rank++)
                System.arraycopy(tmpbuf,packed[rank],recvbuf,recvoffset+displs[rank],recvcounts[rank]*recvtype.Size());

            SCRATCH.give(tmpbuf);
            return;
        }

        int selectionCount = MPIUtil.mean(recvcounts,size);
        int option = selectAlgorithm(ALLGATHERV_TAG,size,selectionCount);

        if((option==NB_BDE_ALLGATHERV || option==BTe_ALLGATHERV) && (size != Integer.highestOneBit(size)))
        {
            if(SELECT_AUTO)
                option = NB_ALLGATHERV;
            else
                throw error(new MPIErrIntern("Nprocs in BDE Allgatherv/BT (Exotic) Allgatherv must be equal to 2^p"));
        }

        CollectiveLog.selected(ALLGATHERV_TAG,option,me,size,selectionCount);

        if (option == NB_BDE_ALLGATHERV)
            nbBDEAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,0,size-1,me);
        else if (option == B_BKT_ALLGATHERV)
            bBKTAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,me,size);
        else if (option == DUPLEX_ALLGATHERV)
        {
            Gatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,0);
            Bcast(recvbuf,recvoffset,MPIUtil.counts(0,size-1,recvcounts),recvtype,0);
        }
        else if (option == NB_BKT_ALLGATHERV)
            nbBKTAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,me,size);
        else if (option == NB_ALLGATHERV)
            nbFTAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,me,size);
        else if (option == BTe_ALLGATHERV)
            BTeAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,me,size);
        else
            nbFTAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,me,size);
    }

    /**
     * Non-Blocking BDE Allgatherv
     */
    private void nbBDEAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype,int left,int right,int me) throws MPIException
    {
        int partner = -1;
        Request req;

        if (left == right)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+displs[me],recvcounts[me]*recvtype.Size());
            return;
        }

        int size = right-left+1;
        int mid  = (left+right)/2;

        if(me<=mid) partner = me +(size/2);
        else        partner = me -(size/2);

        if (me<=mid)
            nbBDEAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,left,mid,me);
        else
            nbBDEAllgatherv(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcounts,displs,recvtype,mid+1,right,me);

        if(me<=mid)
        {
            req = isend(recvbuf,recvoffset+displs[left],MPIUtil.counts(left,mid,recvcounts),recvtype,partner,ALLGATHERV_TAG,contextColls);
            req.Wait();
            recv(recvbuf,recvoffset+displs[mid+1],MPIUtil.counts(mid+1,right,recvcounts),recvtype,partner,ALLGATHERV_TAG,contextColls);
        }
        else
        {
            recv(recvbuf,recvoffset+displs[left],MPIUtil.counts(left,mid,recvcounts),recvtype,partner,ALLGATHERV_TAG,contextColls);
            send(recvbuf,recvoffset+displs[mid+1],MPIUtil.counts(mid+1,right,recvcounts),recvtype,partner,ALLGATHERV_TAG,contextColls);
        }
    }

    /**
     * Blocking BKT-Allgatherv
     */
    private void bBKTAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(recvbuf))
        {
            nbBKTAllgatherv(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcounts, displs, recvtype, me, size);
            return;
        }

        int prev = (me - 1 + size) % size;
        int next = (me + 1) % size;
        int curi = me;

        System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+displs[me],recvcounts[me]*recvtype.Size());

        /* In every step the receive is posted before the send, see bBKTAllgather */
        for(int i=0;i<(size-1);i++)
        {
            int following = (curi - 1 + size) % size;
            Request receive = irecv(recvbuf,recvoffset+displs[following],recvcounts[following],recvtype,prev,ALLGATHERV_TAG,contextColls);

            send(recvbuf,recvoffset+displs[curi],recvcounts[curi],recvtype,next,ALLGATHERV_TAG,contextColls);
            receive.Wait();
            curi = following;
        }
    }

    /**
     * Non-Blocking BKT-Allgatherv
     */
    private void nbBKTAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype, int me, int size) throws MPIException
    {
        int prev = me-1;
        int next = me+1;
        int curi = me;

        if (prev<0)
            prev = size-1;
        if (next==size)
            next = 0;

        Request req;
        System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset+displs[me],recvcounts[me]*recvtype.Size());

        for(int i=0;i<(size-1);i++)
        {
            req=isend(recvbuf,recvoffset+displs[curi],recvcounts[curi],recvtype,next,ALLGATHERV_TAG,contextColls);
            curi = curi-1;
            if(curi<0)
                curi = size-1;

            recv(recvbuf,recvoffset+displs[curi],recvcounts[curi],recvtype,prev,ALLGATHERV_TAG,contextColls);
            req.Wait();
        }
    }

    /**
     * Whether the buffer is an array of primitives. With an array of objects the receive of a device is in two phases: the size of the
     * serialized objects arrives first and the receive of the data is only posted when the process waits for the request. A blocking send
     * of the data to a process that has only posted the first phase, and is itself blocked in a send, never completes once the message
     * needs the rendezvous protocol (found with mpidev, 8 processes and objects of more than about 32 KB), so the schedules that send with
     * a blocking call after posting the receives are only used with primitives.
     */
    private static boolean primitives(Object buf)
    {
        return buf.getClass().getComponentType().isPrimitive();
    }

    /**
     * Whether the schedules that post the receives and then send with blocking calls pay for a send of count items of a datatype: the
     * buffer must hold primitives (see {@link #primitives}) and the device must copy the data of a non-blocking send of that size, which a
     * blocking send does not. Otherwise the overlap of the non-blocking sends is what pays.
     */
    private boolean copiesNonBlockingSend(Object buf, int count, Datatype datatype) throws MPIException
    {
        if(!primitives(buf))
            return false;

        return getDevice().copiesNonBlockingSend(messageBytes(buf, count, datatype));
    }

    /**
     * Whether a blocking send of count items of a datatype returns without the matching receive being posted, so that every process can
     * send first and receive afterwards without deadlock: the buffer must hold primitives (see {@link #primitives}) and the device must
     * say that a message of that size in bytes is eager.
     */
    private boolean sendCompletesBeforeReceive(Object buf, int count, Datatype datatype) throws MPIException
    {
        if(!primitives(buf))
            return false;

        return getDevice().sendCompletesBeforeReceive(messageBytes(buf, count, datatype));
    }

    private static int messageBytes(Object buf, int count, Datatype datatype)
    {
        long bytes = (long) count * datatype.Size() * MPIUtil.elementBytes(buf);

        return (int) Math.min(bytes, Integer.MAX_VALUE);
    }

    /**
     * Non-Blocking FT Allgatherv: a non-blocking send and a non-blocking receive for each process, so the sends overlap. A device that
     * copies the data of its non-blocking calls runs {@link #nb2FTAllgatherv} instead, as {@link #nb1FTAlltoall} does.
     */
    private void nbFTAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype, int me, int size) throws MPIException
    {
        if(copiesNonBlockingSend(sendbuf, sendcount, sendtype))
        {
            nb2FTAllgatherv(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcounts, displs, recvtype, me, size);
            return;
        }

        Request req[] = new Request[size];
        Request rreq[] = new Request[size];
        int rcount = -1, roffset = -1, i = 0;

        for (i = 0; i < size; i++)
        {
            if (i != me)
                req[i] = isend(sendbuf, sendoffset, sendcount, sendtype, i, ALLGATHERV_TAG + i + me, contextColls);
        }

        for (i = 0; i < size; i++)
        {
            if (i != me)
                rreq[i] = irecv(recvbuf, recvoffset + displs[i], recvcounts[i], recvtype, i, ALLGATHERV_TAG + i + me, contextColls);
            else
            {
                rcount = recvcounts[i];
                roffset = recvoffset + displs[i];
            }
        }

        System.arraycopy(sendbuf, sendoffset, recvbuf, roffset, rcount*recvtype.Size());

        for (i = 0; i < size; i++)
        {
            if (i != me)
                req[i].Wait();
        }

        for (i = 0; i < size; i++)
        {
            if (i != me)
                rreq[i].Wait();
        }
    }

    /**
     * Non-Blocking FT Allgatherv version 2: all the receives, then blocking sends
     */
    private void nb2FTAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype, int me, int size) throws MPIException
    {
        Request rreq[] = new Request[size];
        int rcount = -1, roffset = -1, i = 0;

        // All the receives are posted before the first (blocking) send, see nb2FTAlltoall
        for (i = 0; i < size; i++)
        {
            if (i != me)
                rreq[i] = irecv(recvbuf, recvoffset + displs[i], recvcounts[i], recvtype, i, ALLGATHERV_TAG + i + me, contextColls);
            else
            {
                rcount = recvcounts[i];
                roffset = recvoffset + displs[i];
            }
        }

        for (i = 0; i < size; i++)
        {
            if (i != me)
                send(sendbuf, sendoffset, sendcount, sendtype, i, ALLGATHERV_TAG + i + me, contextColls);
        }

        System.arraycopy(sendbuf, sendoffset, recvbuf, roffset, rcount*recvtype.Size());

        for (i = 0; i < size; i++)
        {
            if (i != me)
                rreq[i].Wait();
        }
    }

    /**
     * BT (Exotic) Allgatherv
     */
    private void BTeAllgatherv(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] displs,
            Datatype recvtype, int me, int size) throws MPIException
    {
        int total_count=0 ;
        Object tmp_buf = null;

        for(int i=0 ; i<recvcounts.length ; i++)
            total_count += recvcounts[i];

        if(total_count == 0)
            return;

        int pof2 = 1;

        while (pof2 < size)
            pof2 *= 2;

        if (pof2 == size)
            pof2 = 1;
        else
            pof2 = 0;

        tmp_buf = SCRATCH.take(sendtype,total_count);

        int position = 0;

        for (int i=0; i<me ; i++)
            position += recvcounts[i];

        System.arraycopy(sendbuf, sendoffset, tmp_buf, position, recvcounts[me]*recvtype.Size());

        int curr_cnt = recvcounts[me];

        int mask = 0x1;
        int i = 0, dst;
        int dst_tree_root, my_tree_root;
        int send_offset, recv_offset;
        int last_recv_cnt;
        Request recvRequest, sendRequest;
        Status status;
        boolean blockingSend = primitives(tmp_buf);

        while(mask < size)
        {
            dst = me ^ mask;
            dst_tree_root = dst >> i;
        dst_tree_root <<= i;

        my_tree_root = me >> i;
        my_tree_root <<= i;

        send_offset = 0;

        for (int j=0; j<my_tree_root; j++)
            send_offset += recvcounts[j];

        recv_offset = 0;

        for (int j=0; j<dst_tree_root; j++)
            recv_offset += recvcounts[j];

        /* What dst has by now is the blocks of its whole tree, not only its own */
        int receive_cnt = 0;

        for (int j=dst_tree_root; j<Math.min(dst_tree_root+mask, size); j++)
            receive_cnt += recvcounts[j];

        // The receive first and then a blocking send, as in BTeAllreduce, unless the buffer holds objects (see primitives)
        recvRequest = irecv(tmp_buf, recv_offset, receive_cnt, sendtype, dst, ALLGATHERV_TAG, contextColls);

        if(blockingSend)
        {
            send(tmp_buf, send_offset, curr_cnt, sendtype, dst, ALLGATHERV_TAG, contextColls);
            status = recvRequest.Wait();
        }
        else
        {
            sendRequest = isend(tmp_buf, send_offset, curr_cnt, sendtype, dst, ALLGATHERV_TAG, contextColls);
            status = recvRequest.Wait();
            sendRequest.Wait();
        }

        last_recv_cnt = status.Get_count(recvtype);
        curr_cnt += last_recv_cnt;

        mask <<= 1;
        i++;
        } //end while

        position = 0;
        for(int j=0 ; j<size ;j++)
        {
            System.arraycopy(tmp_buf, position, recvbuf, recvoffset+displs[j], recvcounts[j]*recvtype.Size());
            position += recvcounts[j];
        }

        SCRATCH.give(tmp_buf);
    }
    /* END ALLGATHERV */

    /* ALLTOALL */
    /**
     * Extension of {@code Allgather} to the case where each process sends
     * distinct data to each of the receivers. The jth block sent from process i is received
     * by process j and is placed in the ith block of recvbuf.
     * The type signature associated with sendcount, sendtype, at a process must
     * be equal to the type signature associated with recvcount, recvtype at any other process.
     * <p>
     * Java binding of the MPI operation {@code MPI_ALLTOALL}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items sent to each process
     * @param sendtype datatype send buffer items
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcount number of items received from any process
     * @param recvtype datatype of receive buffer items
     */
    public void Alltoall(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype) throws MPIException
    {
        checkComm("Alltoall");
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, sendcount*Size(), sendtype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcount*Size(), recvtype);

            Alltoall(sent.array, sent.offset, sendcount*sendtype.Size(), sent.element, received.array, received.offset, recvcount*recvtype.Size(), received.element);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();
        //all processes send and receive sendcount elements
        int option = selectAlgorithm(ALLTOALL_TAG,size,sendcount);

        CollectiveLog.selected(ALLTOALL_TAG,option,me,size,sendcount);

        if(option==NB1_ALLTOALL)
            nb1FTAlltoall(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if(option==NB2_ALLTOALL)
            nb2FTAlltoall(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if(option==B_ALLTOALL)
            bFTAlltoall(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else if(option==NB_ALLTOALL)
            nbFTAlltoall(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
        else
            nb1FTAlltoall(sendbuf,sendoffset,sendcount,sendtype,recvbuf,recvoffset,recvcount,recvtype,me,size);
    }

    /**
     * Blocking FT Alltoall
     */
    private void bFTAlltoall(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(sendbuf))
        {
            nb1FTAlltoall(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcount, recvtype, me, size);
            return;
        }

        /*
         * A device whose sends of this size complete without the receive (smdev: a copy in memory) cannot deadlock if every process
         * sends to all the others, in rank order, and only then receives, as FastMPJ 1.0_7 did, and that costs less than posting the
         * receives first (about half the time with 4 processes and messages of 1 B to 1 KiB). With any other device that order hangs as
         * soon as a send waits for its receive.
         */
        if(sendCompletesBeforeReceive(sendbuf, sendcount, sendtype))
        {
            for (int i = 0; i < size; i++)
            {
                if (i != me)
                    send(sendbuf, sendoffset + i * sendcount, sendcount, sendtype, i, ALLTOALL_TAG, contextColls);
            }

            for (int i = 0; i < size; i++)
            {
                if (i != me)
                    recv(recvbuf, recvoffset + i * recvcount, recvcount, recvtype, i, ALLTOALL_TAG, contextColls);
            }

            System.arraycopy(sendbuf, sendoffset + me * sendcount, recvbuf, recvoffset + me * recvcount, recvcount*recvtype.Size());
            return;
        }

        /*
         * All the receives are posted first, so a send that waits for its receive (a large message) always finds it posted
         * and the processes cannot deadlock; the sends then go out one after another, starting at the next process so that
         * they do not all hit the same one, and only at the end does the process wait. Waiting inside the loop, one pair of
         * processes at a time, costs one latency per step and made this algorithm twice as slow with small messages.
         */
        Request[] receives = new Request[size];

        for (int k = 1; k < size; k++)
        {
            int source = (me - k + size) % size;
            receives[k] = irecv(recvbuf, recvoffset + source * recvcount, recvcount, recvtype, source, ALLTOALL_TAG, contextColls);
        }

        for (int k = 1; k < size; k++)
        {
            int dest = (me + k) % size;
            send(sendbuf, sendoffset + dest * sendcount, sendcount, sendtype, dest, ALLTOALL_TAG, contextColls);
        }

        for (int k = 1; k < size; k++)
            receives[k].Wait();

        if (sendcount != recvcount)
            throw error(new MPIErrIntern("bFTAlltoall: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, sendoffset + me * sendcount, recvbuf, recvoffset + me * recvcount, recvcount*recvtype.Size());
    }

    /**
     * Non-Blocking FT Alltoall version 1
     * <p>
     * Every process posts a non-blocking send and a non-blocking receive for each of the others, so the sends overlap. A device that
     * copies the data of its non-blocking calls pays two copies per message that way, and runs the schedule of version 2 (all the
     * receives, then blocking sends, one copy at most) instead.
     */
    private void nb1FTAlltoall(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype ,int me, int size) throws MPIException
    {
        if(copiesNonBlockingSend(sendbuf, sendcount, sendtype))
        {
            nb2FTAlltoall(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcount, recvtype, me, size);
            return;
        }

        Request reqs[] = new Request[size];
        Request reqr[] = new Request[size];
        int soffset = -1, scount = -1, roffset = -1, rcount = -1;

        for (int i = 0; i < size; i++)
        {
            if (i != me)
            {
                reqs[i] = isend(sendbuf, sendoffset, sendcount, sendtype, i, ALLTOALL_TAG, contextColls);
                reqr[i] = irecv(recvbuf, recvoffset, recvcount, recvtype, i, ALLTOALL_TAG, contextColls);
            }
            else
            {
                soffset = sendoffset;
                scount = sendcount;
                roffset = recvoffset;
                rcount = recvcount;
            }
            sendoffset += sendcount;
            recvoffset += recvcount;
        }
        //copy from sendbuffer to recvbuffer ...
        if (scount != rcount)
            throw error(new MPIErrIntern("nb1FTAlltoall: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());

        for (int i = 0; i < size; i++)
        {
            if (i == me)
                continue;
            reqs[i].Wait();
        }
        for (int i = 0; i < size; i++)
        {
            if (i == me)
                continue;
            reqr[i].Wait();
        }
    }

    /**
     * Non-Blocking FT Alltoall version 2
     */
    //SEND+IRECV
    private void nb2FTAlltoall(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(sendbuf))
        {
            nb1FTAlltoall(sendbuf, sendoffset, sendcount, sendtype, recvbuf, recvoffset, recvcount, recvtype, me, size);
            return;
        }

        Request req[] = new Request[size];

        /* All the receives are posted before the first (blocking) send: a send to a process that has not started its receives could wait for ever */
        for (int i = 0; i < size; i++)
            if (i != me)
                req[i] = irecv(recvbuf, recvoffset + i * recvcount, recvcount, recvtype, i, ALLTOALL_TAG, contextColls);

        for (int i = 0; i < size; i++)
            if (i != me)
                send(sendbuf, sendoffset + i * sendcount, sendcount, sendtype, i, ALLTOALL_TAG, contextColls);

        if (sendcount != recvcount)
            throw error(new MPIErrIntern("nb2FTAlltoall: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, sendoffset + me * sendcount, recvbuf, recvoffset + me * recvcount, recvcount*recvtype.Size());

        for (int i = 0; i < size; i++)
            if (i != me)
                req[i].Wait();
    }

    /**
     * Non-Blocking FT Alltoall
     * <p>
     * Every process sends to all the others without waiting and then receives from them. The sends start at the next process and go round,
     * so that the processes do not all send to the same one at the same time, and the receives follow the order in which the others reach
     * this process.
     */
    private void nbFTAlltoall(Object sendbuf,
            int sendoffset,
            int sendcount,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int recvcount,
            Datatype recvtype, int me, int size) throws MPIException
    {
        Request req[] = new Request[size];

        for (int k = 1; k < size; k++)
        {
            int dest = (me + k) % size;
            req[k] = isend(sendbuf, sendoffset + dest * sendcount, sendcount, sendtype, dest, ALLTOALL_TAG, contextColls);
        }

        for (int k = 1; k < size; k++)
        {
            int source = (me - k + size) % size;
            recv(recvbuf, recvoffset + source * recvcount, recvcount, recvtype, source, ALLTOALL_TAG, contextColls);
        }

        if (sendcount != recvcount)
            throw error(new MPIErrIntern("nbFTAlltoall: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, sendoffset + me * sendcount, recvbuf, recvoffset + me * recvcount, recvcount*recvtype.Size());

        for (int k = 1; k < size; k++)
            req[k].Wait();
    }
    /* END ALLTOALL */

    /* ALLTOALLV */
    /**
     * Adds flexibility to {@code Alltoall}: location of data for send is
     * specified by {@code sdispls} and location to place data on receive
     * side is specified by {@code rdispls}.
     * The jth block sent from process i is received by process j and is
     * placed in the ith block of recvbuf. These blocks need not all have the same size.
     * The type signature associated with sendcount[j], sendtype at process i must
     * be equal to the type signature associated with recvcounts[i], recvtype at process j.
     * <p>
     * Java binding of the MPI operation {@code MPI_ALLTOALLV}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcounts number of items sent to each process
     * @param sdispls displacements from which to take outgoing data. Entry j specifies the displacement from which to take the outgoing data destined for process j
     * @param sendtype datatype send buffer items
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcounts number of elements received from each process
     * @param rdispls displacements at which to place incoming data. Entry i specifies the displacement at which to place the incoming data from process i
     * @param recvtype datatype of each item in receive buffer
     */
    public void Alltoallv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] sdispls,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] rdispls,
            Datatype recvtype) throws MPIException
    {
        checkComm("Alltoallv");
        if(sendtype instanceof DerivedDatatype || recvtype instanceof DerivedDatatype)
        {
            Staged sent = Staged.readBlocks(this, sendbuf, sendoffset, sendcounts, sdispls, sendtype);
            Staged received = Staged.writeBlocks(this, recvbuf, recvoffset, recvcounts, rdispls, recvtype);

            Alltoallv(sent.array, sent.offset, sent.counts, sent.displs, sent.element, received.array, received.offset, received.counts, received.displs, received.element);
            received.land();
            return;
        }

        int me = Rank();
        int size = Size();
        int option = selectAlgorithm(ALLTOALLV_TAG,size,0);

        CollectiveLog.selected(ALLTOALLV_TAG,option,me,size,0);

        if(option==NB1_ALLTOALLV)
            nb1FTAlltoallv(sendbuf,sendoffset,sendcounts,sdispls, sendtype,recvbuf,recvoffset,recvcounts,rdispls,recvtype,me,size);
        else if(option==NB2_ALLTOALLV)
            nb2FTAlltoallv(sendbuf,sendoffset,sendcounts,sdispls,sendtype,recvbuf,recvoffset,recvcounts,rdispls,recvtype,me,size);
        else if(option==B_ALLTOALLV)
            bFTAlltoallv(sendbuf,sendoffset,sendcounts,sdispls,sendtype,recvbuf,recvoffset,recvcounts,rdispls,recvtype,me,size);
        else if(option==NB_ALLTOALLV)
            nbFTAlltoallv(sendbuf,sendoffset,sendcounts,sdispls,sendtype,recvbuf,recvoffset,recvcounts,rdispls,recvtype,me,size);
        else
            nb1FTAlltoallv(sendbuf,sendoffset,sendcounts,sdispls,sendtype,recvbuf,recvoffset,recvcounts,rdispls,recvtype,me,size);
    }

    /**
     * Blocking FT Alltoallv
     */
    private void bFTAlltoallv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] sdispls,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] rdispls,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(sendbuf))
        {
            nb1FTAlltoallv(sendbuf, sendoffset, sendcounts, sdispls, sendtype, recvbuf, recvoffset, recvcounts, rdispls, recvtype, me, size);
            return;
        }

        /* Pairwise exchange with the receive posted before the send, see bFTAlltoall */
        for (int k = 1; k < size; k++)
        {
            int dest = (me + k) % size, source = (me - k + size) % size;
            Request receive = irecv(recvbuf, recvoffset + rdispls[source], recvcounts[source], recvtype, source, ALLTOALLV_TAG, contextColls);

            send(sendbuf, sendoffset + sdispls[dest], sendcounts[dest], sendtype, dest, ALLTOALLV_TAG, contextColls);
            receive.Wait();
        }

        if (sendcounts[me] != recvcounts[me])
            throw error(new MPIErrIntern("bFTAlltoallv: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, sendoffset + sdispls[me], recvbuf, recvoffset + rdispls[me], recvcounts[me]*recvtype.Size());
    }

    /**
     * Non-Blocking FT Alltoallv version 1: the schedule of {@link #nb1FTAlltoall}, with the same choice for a device that copies the
     * data of its non-blocking calls
     */
    private void nb1FTAlltoallv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] sdispls,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] rdispls,
            Datatype recvtype, int me, int size) throws MPIException
    {
        if(copiesNonBlockingSend(sendbuf, MPIUtil.max(sendcounts), sendtype))
        {
            nb2FTAlltoallv(sendbuf, sendoffset, sendcounts, sdispls, sendtype, recvbuf, recvoffset, recvcounts, rdispls, recvtype, me, size);
            return;
        }

        Request reqs[] = new Request[size];
        Request reqr[] = new Request[size];
        int soffset = -1, scount = -1, roffset = -1, rcount = -1;

        for (int i = 0; i < size; i++)
        {
            if (i != me)
            {
                reqs[i] = isend(sendbuf, sendoffset + sdispls[i], sendcounts[i], sendtype, i, ALLTOALLV_TAG, contextColls);
                reqr[i] = irecv(recvbuf, recvoffset + rdispls[i], recvcounts[i], recvtype, i, ALLTOALLV_TAG, contextColls);
            }
            else
            {
                soffset = sendoffset + sdispls[i];
                scount = sendcounts[i];
                roffset = recvoffset + rdispls[i];
                rcount = recvcounts[i];
            }
        }
        //copy from sendbuffer to recvbuffer ...
        if (scount != rcount)
            throw error(new MPIErrIntern("nb1FTAlltoallv: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());

        for (int i = 0; i < size; i++)
        {
            if (i == me)
                continue;
            reqs[i].Wait();
        }
        for (int i = 0; i < size; i++)
        {
            if (i == me)
                continue;
            reqr[i].Wait();
        }
    }

    /**
     * Non-Blocking FT Alltoall version 2
     */
    //SEND+IRECV
    private void nb2FTAlltoallv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] sdispls,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] rdispls,
            Datatype recvtype, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(sendbuf))
        {
            nb1FTAlltoallv(sendbuf, sendoffset, sendcounts, sdispls, sendtype, recvbuf, recvoffset, recvcounts, rdispls, recvtype, me, size);
            return;
        }

        Request req[] = new Request[size];

        /* All the receives are posted before the first (blocking) send, see nb2FTAlltoall */
        for (int i = 0; i < size; i++)
            if (i != me)
                req[i] = irecv(recvbuf, recvoffset + rdispls[i], recvcounts[i], recvtype, i, ALLTOALLV_TAG, contextColls);

        for (int i = 0; i < size; i++)
            if (i != me)
                send(sendbuf, sendoffset + sdispls[i], sendcounts[i], sendtype, i, ALLTOALLV_TAG, contextColls);

        if (sendcounts[me] != recvcounts[me])
            throw error(new MPIErrIntern("nb2FTAlltoallv: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, sendoffset + sdispls[me], recvbuf, recvoffset + rdispls[me], recvcounts[me]*recvtype.Size());

        for (int i = 0; i < size; i++)
            if (i != me)
                req[i].Wait();
    }

    /**
     * Non-Blocking FT Alltoall
     */
    private void nbFTAlltoallv(Object sendbuf,
            int sendoffset,
            int[] sendcounts,
            int[] sdispls,
            Datatype sendtype,
            Object recvbuf,
            int recvoffset,
            int[] recvcounts,
            int[] rdispls,
            Datatype recvtype, int me, int size) throws MPIException
    {
        Request req[] = new Request[size];
        int soffset = -1, scount = -1, roffset = -1, rcount = -1;

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                req[i] = isend(sendbuf, sendoffset + sdispls[i], sendcounts[i], sendtype, i, ALLTOALLV_TAG, contextColls);
            else
            {
                soffset = sendoffset + sdispls[i];
                scount = sendcounts[i];
            }
        }

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                recv(recvbuf, recvoffset + rdispls[i], recvcounts[i], recvtype, i, ALLTOALLV_TAG, contextColls);
            else
            {
                roffset = recvoffset + rdispls[i];
                rcount = recvcounts[i];
            }
        }

        //copy from sendbuffer to recvbuffer ...
        if (scount != rcount)
            throw error(new MPIErrIntern("nbFTAlltoallv: rcount is not equal to scount, this should never happen..."));

        System.arraycopy(sendbuf, soffset, recvbuf, roffset, rcount*recvtype.Size());

        for (int i = 0; i < size; i++)
        {
            if (i == me)
                continue;

            req[i].Wait();
        }
    }
    /* END ALLTOALLV */

    /* REDUCE */
    /**
     * Combine elements in input buffer of each process using the reduce
     * operation, and return the combined value in the output buffer of the
     * root process. Arguments count, datatype, op and root must be the same
     * in all processes. Input and output buffers have the same length and elements
     * of the same type. Each process can provide one element, or a sequence of elements,
     * in which case the combine operation is executed element-wise on each entry of the sequence.
     * <p>
     * Java binding of the MPI operation {@code MPI_REDUCE}.
     * <p>
     * {@code op} can be a predefined operation or an user-defined operation.
     * The predefined operations are available in Java as {@code MPI.MAX},
     * {@code MPI.MIN}, {@code MPI.SUM}, {@code MPI.PROD}, {@code MPI.LAND},
     * {@code MPI.BAND}, {@code MPI.LOR}, {@code MPI.BOR}, {@code MPI.LXOR},
     * {@code MPI.BXOR}, {@code MPI.MINLOC} and {@code MPI.MAXLOC}.
     * The operation is always assumed to be associative. The datatype must be
     * compatible with op.
     * <p>
     * <em>Derived datatypes</em> (this applies to {@code Allreduce},
     * {@code Reduce_scatter} and {@code Scan} too). A user-defined operation
     * receives whole items and the datatype of the reduction, with the items laid out
     * as the datatype has them (MPI-1.3, 4.9.4: {@code w[i] = u[i] o v[i]} for
     * each item); when the datatype is not a block of consecutive elements the
     * operands are copied to that layout and back. A predefined operation
     * accepts a derived datatype too and combines the elements of its items one
     * by one with their base type: this is an extension, since MPI-1.3 (4.9.1) defines
     * them only for the predefined datatypes and mpiJava 1.2 does not say.
     * {@code MPI.MAXLOC} and {@code MPI.MINLOC} are refused with a derived
     * datatype, because they need the pair datatypes. With {@code MPI.OBJECT}
     * (or a derived datatype of it) only user-defined operations can be used, and
     * the function receives the objects in an array of {@code Object}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param recvbuf receive buffer array (significant only at root)
     * @param recvoffset initial offset in receive buffer
     * @param count number of items in send buffer
     * @param datatype data type of each item in send buffer
     * @param op reduce operation
     * @param root rank of root process
     */
    public void Reduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root) throws MPIException
    {
        checkComm("Reduce");
        checkRoot("Reduce", root);
        checkOp("Reduce", op);
        if(reducesLayout(datatype, op))
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, Rank() == root ? count : 0, datatype);

            Reduce(sent.array, sent.offset, received.array, received.offset, count, packedItem(datatype), layoutOp(op, datatype), root);
            received.land();
            return;
        }

        if(reducesElements(datatype, op))
        {
            checkElementwise(op);

            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, Rank() == root ? count : 0, datatype);

            Reduce(sent.array, sent.offset, received.array, received.offset, count*datatype.Size(), sent.element, op, root);
            received.land();
            return;
        }
        int me   = Rank();
        int size = Size();

        if(!op.commutes())
        {
            orderedReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,me,size);
            return;
        }

        int option = selectAlgorithm(REDUCE_TAG,size,count);

        CollectiveLog.selected(REDUCE_TAG,option,me,size,count);

        if (option==MST_REDUCE)
            MSTReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,0,size-1,me,size);
        else if (option==B_REDUCE)
            bFTReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,me,size);
        else if (option==NB_REDUCE)
            nbFTReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,me,size);
        else
            nbFTReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,me,size);
    }

    /**
     * Blocking FT Reduce
     */
    private void bFTReduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root, int me, int size) throws MPIException
    {
        if (me != root)
            send(sendbuf, sendoffset, count, datatype, root, REDUCE_TAG, contextColls);
        else
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            Object tmpbuf = SCRATCH.take(datatype,count);

            for (int i = 0; i < size; i++)
            {
                if (i == me)
                    continue;

                recv(tmpbuf, 0, count, datatype, i, REDUCE_TAG, contextColls);
                op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
            }

            SCRATCH.give(tmpbuf);
        }
    }

    /**
     * MST-Reduce
     */
    private void MSTReduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root,
            int left,int right,int me,int size) throws MPIException
            {
        if (me==root)
            MSTReduce2(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,0,size-1,me);
        else
        {
            Object tmpbuf = SCRATCH.take(datatype,count);
            MSTReduce2(sendbuf,sendoffset,tmpbuf,0,count,datatype,op,root,0,size-1,me);
            SCRATCH.give(tmpbuf);
        }
            }

    /**
     * Auxiliary MST-Reduce
     */
    private void MSTReduce2(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root,
            int left, int right, int me) throws MPIException
    {
        int srce;
        int mid;

        if (left==right)
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            return;
        }
        mid = (left+right)/2;

        if (root<=mid)
            srce = right;
        else
            srce = left;

        if ((me<=mid)&&(root<=mid))
            MSTReduce2(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,left,mid,me);
        else if ((me<=mid)&&(root>mid))
            MSTReduce2(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,srce,left,mid,me);
        else if ((me>mid)&&(root<=mid))
            MSTReduce2(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,srce,mid+1,right,me);
        else if ((me>mid)&&(root>mid))
            MSTReduce2(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,root,mid+1,right,me);

        if (me == srce)
            send(recvbuf,recvoffset,count,datatype,root,REDUCE_TAG,contextColls);
        if (me == root)
        {
            Object tmpbuf = SCRATCH.take(datatype, count);
            recv(tmpbuf,0,count,datatype,srce,REDUCE_TAG,contextColls);
            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
            SCRATCH.give(tmpbuf);
        }
    }

    /**
     * Non-Blocking FT Reduce
     */
    private void nbFTReduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int root, int me, int size) throws MPIException
    {
        Request req = null;

        if (me != root)
            req = isend(sendbuf, sendoffset, count, datatype, root, REDUCE_TAG, contextColls);
        else
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            Object tmpbuf = SCRATCH.take(datatype,count);

            for (int i = 0; i < size; i++)
            {
                if (i == me)
                    continue;

                recv(tmpbuf, 0, count, datatype, i, REDUCE_TAG, contextColls);
                op.perform(tmpbuf, 0 , recvbuf, recvoffset, count, datatype);
            }

            SCRATCH.give(tmpbuf);
        }

        if (me != root)
            req.Wait();
    }
    /* END REDUCE */

    /* ALLREDUCE */
    /**
     * Same as {@code Reduce} except that the result appears in the receive
     * buffer of all processes in the group. All processes must receive identical results.
     * <p>
     * Java binding of the MPI operation {@code MPI_ALLREDUCE}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param count number of items in send buffer
     * @param datatype data type of each item in send buffer
     * @param op reduce operation
     */
    public void Allreduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op) throws MPIException
    {
        checkComm("Allreduce");
        checkOp("Allreduce", op);
        if(reducesLayout(datatype, op))
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, count, datatype);

            Allreduce(sent.array, sent.offset, received.array, received.offset, count, packedItem(datatype), layoutOp(op, datatype));
            received.land();
            return;
        }

        if(reducesElements(datatype, op))
        {
            checkElementwise(op);

            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, count, datatype);

            Allreduce(sent.array, sent.offset, received.array, received.offset, count*datatype.Size(), sent.element, op);
            received.land();
            return;
        }
        int me   = Rank();
        int size = Size();

        if(!op.commutes())
        {
            orderedReduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,0,me,size);
            Bcast(recvbuf,recvoffset,count,datatype,0);
            return;
        }

        int option = selectAlgorithm(ALLREDUCE_TAG,size,count);

        if((option==NB_BDE_ALLREDUCE || option==B_BDE_ALLREDUCE || option==BTe_ALLREDUCE) && (size != Integer.highestOneBit(size)))
        {
            if(SELECT_AUTO)
                option = NB_ALLREDUCE;
            else
                throw error(new MPIErrIntern("Nprocs in BDE Allreduce/BT (Exotic) Allreduce must be equal to 2^p"));
        }

        CollectiveLog.selected(ALLREDUCE_TAG,option,me,size,count);

        if (option == B_BDE_ALLREDUCE)
        {
            Object tmpbuf = SCRATCH.take(datatype,count);
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset,count*datatype.Size());
            bBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,0,size-1,me,tmpbuf);
            SCRATCH.give(tmpbuf);
        }
        else if (option == NB_BDE_ALLREDUCE)
        {
            Object tmpbuf = SCRATCH.take(datatype,count);
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset,count*datatype.Size());
            nbBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,0,size-1,me,tmpbuf);
            SCRATCH.give(tmpbuf);
        }
        else if (option == DUPLEX_ALLREDUCE)
        {
            Reduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,0);
            Bcast(recvbuf,recvoffset,count,datatype,0);
        }
        else if (option == NB_ALLREDUCE)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset,count*datatype.Size());
            nbFTAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
        else if (option == BTe_ALLREDUCE)
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset,count*datatype.Size());
            BTeAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
        else
        {
            System.arraycopy(sendbuf,sendoffset,recvbuf,recvoffset,count*datatype.Size());
            nbFTAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
    }

    /**
     * Blocking BDE Allreduce
     */
    private void bBDEAllreduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int left, int right, int me, Object tmpbuf) throws MPIException
    {
        if(left==right)
            return;

        int size = right-left+1;
        int mid  = (left+right)/2;
        int partner = 0;

        if(me<=mid) partner = me + (size/2);
        else	    partner = me - (size/2);

        if(me<=mid)
        {
            send(recvbuf,recvoffset,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            recv(tmpbuf,0,count,datatype,partner,ALLREDUCE_TAG,contextColls);

            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
        }
        else
        {
            recv(tmpbuf,0,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            send(recvbuf,recvoffset,count,datatype,partner,ALLREDUCE_TAG,contextColls);

            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
        }
        if (me<=mid)
            bBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,left,mid,me,tmpbuf);
        else
            bBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,mid+1,right,me,tmpbuf);
    }

    /**
     * Non-Blocking BDE Allreduce
     */
    private void nbBDEAllreduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int left, int right, int me, Object tmpbuf) throws MPIException
    {
        if(left==right)
            return;

        int size = right-left+1;
        int mid  = (left+right)/2;
        int partner = 0;
        Request req;

        if(me<=mid) partner = me + (size/2);
        else	    partner = me - (size/2);

        if(me<=mid)
        {
            req = isend(recvbuf,recvoffset,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            recv(tmpbuf,0,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            req.Wait();
            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
        }
        else
        {
            recv(tmpbuf,0,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            req = isend(recvbuf,recvoffset,count,datatype,partner,ALLREDUCE_TAG,contextColls);
            req.Wait();
            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
        }
        if (me<=mid)
            nbBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,left,mid,me,tmpbuf);
        else
            nbBDEAllreduce(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,mid+1,right,me,tmpbuf);
    }

    /**
     * Non-Blocking FT Allreduce
     */
    private void nbFTAllreduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        Request req[] = new Request[size];
        Object tmpbuf = SCRATCH.take(datatype, count);

        for (int i = 0; i < req.length; i++)
        {
            if (i != me)
                req[i] = isend(sendbuf, sendoffset, count, datatype, i, ALLREDUCE_TAG, contextColls);
        }

        for (int i = 0; i < size; i++)
        {
            if (i != me)
            {
                recv(tmpbuf, 0, count, datatype, i, ALLREDUCE_TAG, contextColls);
                op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
            }
        }

        for (int i = 0; i < size; i++)
        {
            if (i != me)
                req[i].Wait();
        }

        SCRATCH.give(tmpbuf);
    }

    /**
     * BT (Exotic) Allreduce
     */
    private void BTeAllreduce(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        int mask = 0x1, dst;
        Request recvRequest;
        Object tmpbuf = SCRATCH.take(datatype, count);

        while(mask < size)
        {
            dst = me ^ mask;

            /*
             * The receive is posted before the blocking send, so the two processes cannot wait for each other; a blocking send needs no
             * copy of the data in a device that cannot use the array while the call is pending, which a non-blocking one does
             */
            recvRequest = irecv(tmpbuf, 0, count, datatype, dst, ALLREDUCE_TAG, contextColls);
            send(recvbuf, recvoffset, count, datatype, dst, ALLREDUCE_TAG, contextColls);
            recvRequest.Wait();

            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
            mask <<= 1;
        }

        SCRATCH.give(tmpbuf);
    }
    /* END ALLREDUCE */

    /* REDUCE_SCATTER */
    /**
     * Combine elements in input buffer of each process using the reduce
     * operation, and scatter the combined values over the output buffers
     * of the processes. The ith segment in result vector is sent to process i and stored
     * in the receive buffer defined by recvbuf, recvcounts[i] and datatype.
     * <p>
     * Java binding of the MPI operation {@code MPI_REDUCE_SCATTER}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcounts numbers of result elements distributed to each process. Array must be identical on all calling processes.
     * @param datatype data type of each item in send buffer
     * @param op reduce operation
     */
    public void Reduce_scatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op) throws MPIException
    {
        checkComm("Reduce_scatter");
        checkOp("Reduce_scatter", op);
        if(reducesLayout(datatype, op))
        {
            int total = 0;

            for(int i = 0; i < Size(); i++)
                total += recvcounts[i];

            Staged sent = Staged.read(this, sendbuf, sendoffset, total, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcounts[Rank()], datatype);

            Reduce_scatter(sent.array, sent.offset, received.array, received.offset, recvcounts, packedItem(datatype), layoutOp(op, datatype));
            received.land();
            return;
        }

        if(reducesElements(datatype, op))
        {
            checkElementwise(op);

            int total = 0;

            for(int i = 0; i < Size(); i++)
                total += recvcounts[i];

            Staged sent = Staged.read(this, sendbuf, sendoffset, total, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, recvcounts[Rank()], datatype);

            Reduce_scatter(sent.array, sent.offset, received.array, received.offset, Staged.scale(recvcounts, datatype.Size()), sent.element, op);
            received.land();
            return;
        }
        int me   = Rank();
        int size = Size();

        if(!op.commutes())
        {
            orderedReduceScatter(sendbuf,sendoffset,recvbuf,recvoffset,recvcounts,datatype,op,me,size);
            return;
        }

        int selectionCount = MPIUtil.mean(recvcounts,size);
        int option = selectAlgorithm(REDUCE_SCATTER_TAG,size,selectionCount);

        if(((option==B_BDE_REDUCESCATTER )||(option==NB_BDE_REDUCESCATTER)) && (size != Integer.highestOneBit(size)))
        {
            if(SELECT_AUTO)
                option = DUPLEX_REDUCESCATTER;
            else
                throw error(new MPIErrIntern("Nprocs in BDEReduceScatter must be equal to 2^p"));
        }

        /*
         * The algorithms combine in place in a buffer as large as the whole vector (the sum of the counts) and leave the block of
         * the process at its start; the receive buffer only has to have room for that block, and nothing else of it changes
         */
        int total = MPIUtil.counts(0,size-1,recvcounts);
        Object work = SCRATCH.take(datatype,total);

        CollectiveLog.selected(REDUCE_SCATTER_TAG,option,me,size,selectionCount);

        if (option == B_BDE_REDUCESCATTER)
        {
            System.arraycopy(sendbuf,sendoffset,work,0,total*datatype.Size());
            bBDEReduceScatter(sendbuf, sendoffset, work, 0, recvcounts, datatype, op, 0, size-1, me);
            System.arraycopy(work,MPIUtil.offset(0,me,recvcounts,datatype.Size()),work,0,recvcounts[me]*datatype.Size());
        }
        else if (option == NB_BDE_REDUCESCATTER)
        {
            System.arraycopy(sendbuf,sendoffset,work,0,total*datatype.Size());
            nbBDEReduceScatter(sendbuf, sendoffset, work, 0, recvcounts, datatype, op, 0, size-1, me);
            System.arraycopy(work,MPIUtil.offset(0,me,recvcounts,datatype.Size()),work,0,recvcounts[me]*datatype.Size());
        }
        else if (option==B_BKT_REDUCESCATTER)
        {
            System.arraycopy(sendbuf,sendoffset,work,0,total*datatype.Size());
            bBKTReduceScatter(sendbuf,sendoffset,work,0,recvcounts,datatype,op,me,size);
        }
        else if (option==NB_BKT_REDUCESCATTER)
        {
            System.arraycopy(sendbuf,sendoffset,work,0,total*datatype.Size());
            nbBKTReduceScatter(sendbuf,sendoffset,work,0,recvcounts,datatype,op,me,size);
        }
        else
            DuplexReduceScatter(sendbuf,sendoffset,work,0,recvcounts,datatype,op,me,size);

        System.arraycopy(work,0,recvbuf,recvoffset,recvcounts[me]*datatype.Size());
        SCRATCH.give(work);
    }

    /**
     * Blocking BDE ReduceScatter
     */
    private void bBDEReduceScatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int left, int right, int me) throws MPIException
    {
        int partner = -1;

        if (left == right)
            return;

        int size = right-left+1;
        int mid  = (left+right)/2;

        if(me<=mid) partner = me +(size/2);
        else        partner = me -(size/2);

        if(me<=mid)
        {
            send(recvbuf,MPIUtil.offset(recvoffset,mid+1,recvcounts,datatype.Size()),MPIUtil.counts(mid+1,right,recvcounts),datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            int count = MPIUtil.counts(left,mid,recvcounts);
            int offset = MPIUtil.offset(recvoffset,left,recvcounts,datatype.Size());

            Object tmpbuf = SCRATCH.take(datatype,count);
            recv(tmpbuf,0,count,datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            //operation
            int position = 0;

            for (int i=left; i<(mid+1); i++)
            {
                op.perform(tmpbuf, position, recvbuf, offset, recvcounts[i], datatype);
                offset +=recvcounts[i]*datatype.Size();
                position +=recvcounts[i]*datatype.Size();
            }

            SCRATCH.give(tmpbuf);
        }
        else
        {
            int count = MPIUtil.counts(mid+1,right,recvcounts);
            int offset = MPIUtil.offset(recvoffset,mid+1,recvcounts,datatype.Size());

            Object tmpbuf = SCRATCH.take(datatype,count);
            recv(tmpbuf,0,count,datatype,partner,REDUCE_SCATTER_TAG,contextColls);
            send(recvbuf,MPIUtil.offset(recvoffset,left,recvcounts,datatype.Size()),MPIUtil.counts(left,mid,recvcounts),datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            //operation
            int position = 0;

            for (int i=mid+1; i<(right+1); i++)
            {
                op.perform(tmpbuf, position, recvbuf, offset, recvcounts[i], datatype);
                offset +=recvcounts[i]*datatype.Size();
                position +=recvcounts[i]*datatype.Size();
            }

            SCRATCH.give(tmpbuf);
        }

        if (me<=mid)
            bBDEReduceScatter(sendbuf,sendoffset,recvbuf,recvoffset,recvcounts,datatype,op,left,mid,me);
        else
            bBDEReduceScatter(sendbuf,sendoffset,recvbuf,recvoffset,recvcounts,datatype,op,mid+1,right,me);
    }

    /**
     * Non-Blocking BDE ReduceScatter
     */
    private void nbBDEReduceScatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int left, int right, int me) throws MPIException
    {
        int partner = -1;
        Request req;
        Object tmpbuf;

        if (left == right)
            return;

        int size = right-left+1;
        int mid  = (left+right)/2;

        if(me<=mid) partner = me +(size/2);
        else        partner = me -(size/2);

        if(me<=mid)
        {
            req = isend(recvbuf,MPIUtil.offset(recvoffset,mid+1,recvcounts,datatype.Size()),MPIUtil.counts(mid+1,right,recvcounts),datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            int count = MPIUtil.counts(left,mid,recvcounts);
            int offset = MPIUtil.offset(recvoffset,left,recvcounts,datatype.Size());

            tmpbuf = SCRATCH.take(datatype,count);
            recv(tmpbuf,0,count,datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            //operation
            int position = 0;

            for (int i=left; i<(mid+1); i++)
            {
                op.perform(tmpbuf, position, recvbuf, offset, recvcounts[i], datatype);
                offset +=recvcounts[i]*datatype.Size();
                position +=recvcounts[i]*datatype.Size();
            }

            SCRATCH.give(tmpbuf);
            req.Wait();
        }
        else
        {
            int count = MPIUtil.counts(mid+1,right,recvcounts);
            int offset = MPIUtil.offset(recvoffset,mid+1,recvcounts,datatype.Size());

            tmpbuf = SCRATCH.take(datatype,count);
            req = isend(recvbuf,MPIUtil.offset(recvoffset,left,recvcounts,datatype.Size()),MPIUtil.counts(left,mid,recvcounts),datatype,partner,REDUCE_SCATTER_TAG,contextColls);
            recv(tmpbuf,0,count,datatype,partner,REDUCE_SCATTER_TAG,contextColls);

            //operation
            int position = 0;

            for (int i=mid+1; i<(right+1); i++)
            {
                op.perform(tmpbuf, position, recvbuf, offset, recvcounts[i], datatype);
                offset +=recvcounts[i]*datatype.Size();
                position +=recvcounts[i]*datatype.Size();
            }

            SCRATCH.give(tmpbuf);
            req.Wait();
        }
        if (me<=mid)
            nbBDEReduceScatter(sendbuf,sendoffset,recvbuf,recvoffset,recvcounts,datatype,op,left,mid,me);
        else
            nbBDEReduceScatter(sendbuf,sendoffset,recvbuf,recvoffset,recvcounts,datatype,op,mid+1,right,me);
    }

    /**
     * Blocking BKT ReduceScatter
     */
    private void bBKTReduceScatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        // With objects the blocking sends below can wait for ever (see primitives): they keep the non-blocking sends
        if(!primitives(recvbuf))
        {
            nbBKTReduceScatter(sendbuf, sendoffset, recvbuf, recvoffset, recvcounts, datatype, op, me, size);
            return;
        }

        int prev = me-1;
        int next = me+1;

        if (prev<0)
            prev = size-1;
        if (next==size)
            next = 0;

        int curi = next;
        Object tmpbuf;

        /* In every step the receive is posted before the send, so that no process waits in a send while its neighbours do the same */
        for(int i=0;i<(size-1);i++)
        {
            int following = (curi + 1) % size;

            tmpbuf = SCRATCH.take(datatype,recvcounts[following]);
            Request receive = irecv(tmpbuf,0,recvcounts[following],datatype,next,REDUCE_SCATTER_TAG,contextColls);

            send(recvbuf,MPIUtil.offset(recvoffset,curi,recvcounts,datatype.Size()),recvcounts[curi],datatype,prev,REDUCE_SCATTER_TAG,contextColls);
            receive.Wait();
            curi = following;

            //operation
            op.perform(tmpbuf, 0, recvbuf, MPIUtil.offset(recvoffset,curi,recvcounts,datatype.Size()), recvcounts[curi], datatype);
            SCRATCH.give(tmpbuf);
        }
        System.arraycopy(recvbuf, MPIUtil.offset(recvoffset,me,recvcounts,datatype.Size()), recvbuf, recvoffset, recvcounts[me]*datatype.Size());
    }

    /**
     * Non-Blocking BKT ReduceScatter
     */
    private void nbBKTReduceScatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        int prev = me-1;
        int next = me+1;

        if (prev<0)
            prev = size-1;
        if (next==size)
            next = 0;

        int curi = next;
        Object tmpbuf;
        Request req;

        for(int i=0;i<(size-1);i++)
        {
            req = isend(recvbuf,MPIUtil.offset(recvoffset,curi,recvcounts,datatype.Size()),recvcounts[curi],datatype,prev,REDUCE_SCATTER_TAG,contextColls);

            curi = curi+1;
            if(curi==size)
                curi = 0;

            tmpbuf = SCRATCH.take(datatype,recvcounts[curi]);
            recv(tmpbuf,0,recvcounts[curi],datatype,next,REDUCE_SCATTER_TAG,contextColls);

            //operation
            op.perform(tmpbuf, 0, recvbuf, MPIUtil.offset(recvoffset,curi,recvcounts,datatype.Size()), recvcounts[curi], datatype);
            SCRATCH.give(tmpbuf);
            req.Wait();
        }
        System.arraycopy(recvbuf, MPIUtil.offset(recvoffset,me,recvcounts,datatype.Size()), recvbuf, recvoffset, recvcounts[me]*datatype.Size());
    }

    /**
     * Duplex ReduceScatter
     */
    private void DuplexReduceScatter(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int[] recvcounts,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        int root = 0;
        int sendcount = 0;
        int i;

        for (i = 0; i < recvcounts.length; i++)
            sendcount += recvcounts[i];

        Reduce(sendbuf, sendoffset, recvbuf, recvoffset, sendcount, datatype, op, root);

        /*
         * The root sends each process its block. It is not done with Scatterv, which takes its displacements as positions in
         * the array: with a datatype of several elements per item (a pair) the blocks start further
         */
        if(me == root)
        {
            for(i=0; i<size; i++)
                if(i != me)
                    send(recvbuf,MPIUtil.offset(recvoffset,i,recvcounts,datatype.Size()),recvcounts[i],datatype,i,REDUCE_SCATTER_TAG,contextColls);

            System.arraycopy(recvbuf,recvoffset,recvbuf,recvoffset,recvcounts[me]*datatype.Size());
        }
        else
            recv(recvbuf,recvoffset,recvcounts[me],datatype,root,REDUCE_SCATTER_TAG,contextColls);
    }
    /* END REDUCE_SCATTER */

    /* SCAN */
    /**
     * Perform a prefix reduction on data distributed across the group.
     * The operation returns, in the recvbuf of the process with rank i, the reduction
     * of the values in the send buffers of processes with ranks 0,...,i (inclusive).
     * Operations supported, semantics and constraints of arguments are as for Reduce.
     * <p>
     * Java binding of the MPI operation {@code MPI_SCAN}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param count number of items in input buffer
     * @param datatype data type of each item in input buffer
     * @param op reduce operation
     */
    public void Scan(Object sendbuf,int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op) throws MPIException
    {
        checkComm("Scan");
        checkOp("Scan", op);
        if(reducesLayout(datatype, op))
        {
            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, count, datatype);

            Scan(sent.array, sent.offset, received.array, received.offset, count, packedItem(datatype), layoutOp(op, datatype));
            received.land();
            return;
        }

        if(reducesElements(datatype, op))
        {
            checkElementwise(op);

            Staged sent = Staged.read(this, sendbuf, sendoffset, count, datatype);
            Staged received = Staged.write(this, recvbuf, recvoffset, count, datatype);

            Scan(sent.array, sent.offset, received.array, received.offset, count*datatype.Size(), sent.element, op);
            received.land();
            return;
        }
        int me = Rank();
        int size = Size();

        if(!op.commutes())
        {
            orderedScan(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
            return;
        }

        int option = selectAlgorithm(SCAN_TAG,size,count);

        CollectiveLog.selected(SCAN_TAG,option,me,size,count);

        if(option==UN_SCAN)
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            unScan(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
        else if(option==NB_SCAN)
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            nbFTScan(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
        else
        {
            System.arraycopy(sendbuf, sendoffset, recvbuf, recvoffset, count*datatype.Size());
            nbFTScan(sendbuf,sendoffset,recvbuf,recvoffset,count,datatype,op,me,size);
        }
    }

    /**
     * One To One Scan
     */
    private void unScan(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        if (me>0)
        {
            Object tmpbuf = SCRATCH.take(datatype,count);
            recv(tmpbuf,0,count,datatype,me-1,SCAN_TAG,contextColls);
            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
            SCRATCH.give(tmpbuf);
        }

        if (me<(size-1))
            send(recvbuf,recvoffset,count,datatype,me+1,SCAN_TAG,contextColls);
    }

    /**
     * Non-Blocking FT Scan
     */
    private void nbFTScan(Object sendbuf, int sendoffset,
            Object recvbuf, int recvoffset, int count,
            Datatype datatype, Op op, int me, int size) throws MPIException
    {
        Object tmpbuf = SCRATCH.take(datatype,count);
        Request req[] = new Request[size];

        for (int i = (size - 1); i > me; i--)
            req[i] = isend(sendbuf, sendoffset, count, datatype, i, SCAN_TAG, contextColls);

        for (int i = 0; i < me; i++)
        {
            recv(tmpbuf, 0, count, datatype, i, SCAN_TAG, contextColls);
            op.perform(tmpbuf, 0, recvbuf, recvoffset, count, datatype);
        }

        SCRATCH.give(tmpbuf);

        for (int i = (size - 1); i > me; i--)
            req[i].Wait();
    }
    /* END SCAN */

    /* END COLLECTIVE OPERATIONS */

    /* PROCESS TOPOLOGIES OPERATIONS */

    /**
     * Create a graph topology communicator whose group is a subset
     * of the group of this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_GRAPH_CREATE}.
     * <p>
     * The number of nodes in the graph, <em>nnodes</em>, is taken
     * to be size of the {@code index} argument.  The size of array
     * {@code edges} must be {@code index[}<em>nnodes</em>{@code  - 1]}.
     *
     * @param index node degrees
     * @param edges graph edges
     * @param reorder {@code true} if ranking may be reordered, {@code false} if not
     * @return new graph topology communicator
     */
    public Graphcomm Create_graph(int[] index, int[] edges, boolean reorder) throws MPIException
    {
        checkComm("Create_graph");
        Group newGroup = this.Group();
        int totalProcesses = newGroup.Size();
        int nnodes = index.length;

        if(edges.length != index[nnodes-1])
            throw error(new MPIErrArg("Error in Intracomm.Create_graph() method: edges array has no size index[nnodes-1], where "+
            "nnodes is equals to the index array size."));

        if (nnodes > totalProcesses)
            throw error(new MPIErrArg("Error in Intracomm.Create_graph() method: total nodes <"+nnodes+"> are greater than "+
                    " total processes <"+totalProcesses+">."));

        if (nnodes < totalProcesses)
        {
            int[] excl = new int[totalProcesses-nnodes];

            for (int i = 0; i < excl.length; i++)
                excl[i] = i + nnodes;

            newGroup = newGroup.Excl(excl);
        }

        int context = GetNewIntracommContext();

        if (newGroup.Rank() == MPI.UNDEFINED)
            return new Graphcomm();

        return passErrhandlerTo(new Graphcomm(index, edges, reorder, this.getDevice(), newGroup, context));
    }

    /**
     * Create a Cartesian topology communicator whose group is a subset
     * of the group of this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_CREATE}.
     * <p>
     * The number of dimensions of the Cartesian grid is taken to be the size
     * of the {@code dims} argument. The array {@code periods} must be the
     * same size.
     *
     * @param dims the number of processes in each dimension
     * @param periods {@code true} if grid is periodic, {@code false} if not, in each dimension
     * @param reorder {@code true} if ranking may be reordered, {@code false} if not
     * @return new Cartesian topology communicator
     */
    public Cartcomm Create_cart(int[] dims, boolean[] periods, boolean reorder) throws MPIException
    {
        checkComm("Create_cart");
        Group newGroup = this.Group();
        int totalProcesses = newGroup.Size();
        int places = 1;

        if(dims.length != periods.length)
            throw error(new MPIErrArg("Error in Intracomm.Create_cart() method: dims array has not the same size than periods array."));

        for (int i = 0; i < dims.length; i++)
        {
            if (dims[i] < 0)
                throw error(new MPIErrDims("Error in Intracomm.Create_cart() method: dims["+i+"] is less than than 0."));
            places *= dims[i];
        }

        if (places > totalProcesses)
        {
            throw error(new MPIErrArg("Error in Intracomm.Create_cart() method: total grid positions <"+places+"> are greater than "+
                    "total processes <"+totalProcesses+">."));
        }

        if (places < totalProcesses)
        {
            int[] excl = new int[totalProcesses-places];

            for (int i = 0; i < excl.length; i++)
                excl[i] = i + places;

            newGroup = newGroup.Excl(excl);
        }

        int context = GetNewIntracommContext();

        if (newGroup.Rank() == MPI.UNDEFINED)
            return new Cartcomm();

        return passErrhandlerTo(new Cartcomm(dims, periods, reorder, this.getDevice(), newGroup, context));
    }

    /* CONTEXT RELATED STATIC METHODS */

    private int GetNewIntracommContext()
    {
        int context[] = new int[1];
        int highestContext[] = new int[1];
        context[0] = Comm.getNextContextID(this.getGroup());

        this.Allreduce(context, 0, highestContext, 0, 1, MPI.INT, MPI.MAX);
        Comm.setNextContextID(highestContext[0]);

        return highestContext[0];
    }
}
