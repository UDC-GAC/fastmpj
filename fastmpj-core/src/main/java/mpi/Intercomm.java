package mpi;


/** A communicator for the communication between two disjoint groups of processes. */
public class Intercomm extends Comm
{
    private Comm peerIntracommunicator;
    private Intracomm localIntracommunicator;
    private Group localGroup;
    private Group remoteGroup;
    private int localLeader;
    /* The rank of the leader of the other group in that group, known only by the leader of the local group */
    private int remoteLeader;

    private static final int AGREE_TAG = 0;

    /* Constructor used to create inter-communicators */
    Intercomm(Comm peerIntracommunicator, Intracomm localIntracommunicator, Group remoteGroup, int localLeader, int remoteLeader, int context)
    {
        super(localIntracommunicator.getDevice(), remoteGroup, context);
        this.peerIntracommunicator = peerIntracommunicator;
        this.localIntracommunicator = localIntracommunicator;
        this.localGroup = localIntracommunicator.Group();
        this.remoteGroup = remoteGroup;
        this.localLeader = localLeader;
        this.remoteLeader = remoteLeader;
        this.setIntercomm(true);

        // The processes of both groups communicate in its contexts
        es.udc.gac.fastmpj.xxdev.ProcessID[] local = this.localGroup.getPids();
        es.udc.gac.fastmpj.xxdev.ProcessID[] remote = remoteGroup.getPids();
        es.udc.gac.fastmpj.xxdev.ProcessID[] members = new es.udc.gac.fastmpj.xxdev.ProcessID[local.length + remote.length];

        System.arraycopy(local, 0, members, 0, local.length);
        System.arraycopy(remote, 0, members, local.length, remote.length);
        this.createContexts(members);
    }

    @Override
    public mpi.Group Group() throws MPIException
    {
        checkComm("Group");
        return this.localGroup;
    }

    @Override
    public int Rank() throws MPIException
    {
        checkComm("Rank");
        return this.localGroup.Rank();
    }

    @Override
    public int Size() throws MPIException
    {
        checkComm("Size");
        return this.localGroup.Size();
    }

    @Override
    public Comm clone() throws MPIException
    {
        checkComm("clone");
        int context = this.agree(0)[0];

        return passErrhandlerTo(new Intercomm(this.peerIntracommunicator, this.localIntracommunicator, this.remoteGroup, this.localLeader, this.remoteLeader, context));
    }

    /**
     * The processes of both groups agree on a context that is new for all of them (the highest of the proposals) and the leaders
     * give each other a value, which the processes of each group get from their leader. Returns the context and the value of the other group.
     */
    private int[] agree(int value) throws MPIException
    {
        int[] proposal = {Comm.getNextContextID(this.localGroup)};
        int[] localContext = new int[1];

        this.localIntracommunicator.Allreduce(proposal, 0, localContext, 0, 1, MPI.INT, MPI.MAX);

        int[] remote = new int[2];

        if(this.localIntracommunicator.Rank() == this.localLeader)
        {
            int[] mine = {localContext[0], value};
            Request sent = this.isend(mine, 0, 2, MPI.INT, this.remoteLeader, AGREE_TAG, this.getContextColls());

            this.recv(remote, 0, 2, MPI.INT, this.remoteLeader, AGREE_TAG, this.getContextColls());
            sent.Wait();
        }

        this.localIntracommunicator.Bcast(remote, 0, 2, MPI.INT, this.localLeader);

        int context = Math.max(localContext[0], remote[0]);

        Comm.setNextContextID(context);

        return new int[] {context, remote[1]};
    }

    /**
     * Determines the size of the remote group associated with an
     * inter-communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_REMOTE_SIZE}.
     *
     * @return number of process in remote group of this communicator
     */
    public int Remote_size() throws MPIException
    {
        checkComm("Remote_size");
        return this.remoteGroup.Size();
    }

    /**
     * Return the remote group.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_REMOTE_GROUP}.
     *
     * @return remote group of this communicator
     */
    public Group Remote_group() throws MPIException
    {
        checkComm("Remote_group");
        return this.remoteGroup;
    }

    /**
     * Creates an intra-communicator from the union of the two groups in this
     * inter-communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_INTERCOMM_MERGE}.
     * <p>
     * The {@code high} argument is used to order the groups when creating the new
     * intra-communicator. All processes should provide the same {@code high} value
     * within each of the two groups. If processes in one group provided the value
     * {@code high} = false and processes in the other group provided the value
     * {@code high} = true then the union orders the "low" group before the "high"
     * group. If all processes provided the same {@code high} argument then the order
     * of the union is arbitrary. This call is blocking and collective within the union
     * of the two groups.
     *
     * @param high true if the local group has higher ranks in combined group
     * @return new intra-communicator
     */
    public Intracomm Merge(boolean high) throws MPIException
    {
        checkComm("Merge");
        int[] agreed = this.agree(high ? 1 : 0);
        boolean remoteHigh = agreed[1] == 1;
        boolean localFirst;

        if(high != remoteHigh)
            localFirst = !high;
        else
            /* Both said the same: the order is arbitrary, but it has to be the same for everybody */
            localFirst = this.localGroup.getPids()[0].getRank() < this.remoteGroup.getPids()[0].getRank();

        Group newGroup = localFirst ? Group.Union(this.localGroup, this.remoteGroup) : Group.Union(this.remoteGroup, this.localGroup);

        return passErrhandlerTo(new Intracomm(this.getDevice(), newGroup, agreed[0]));
    }
}
