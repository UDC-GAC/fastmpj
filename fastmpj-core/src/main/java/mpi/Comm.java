package mpi;

import java.lang.reflect.Array;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * A communicator: a group of processes and the context in which they communicate. It is the base of {@link Intracomm} and {@link Intercomm}.
 */
public abstract class Comm
{
    private static final System.Logger LOG = System.getLogger(Comm.class.getName());

    private static int contextID = 2000;

    private int contextPt2pt;
    int contextColls;
    private Group group;
    private Device device;
    private String name;
    private boolean intercomm;
    private Errhandler errhandler = MPI.ERRORS_RETURN;
    //Usage of a HashMap requires explicit synchronized
    private Map<Keyval,Object> attributes;

    /* Constructor used to create the COMM_NULL intra-communicator */
    Comm()
    {
        this.device = null;
        this.group = MPI.GROUP_NULL;
        this.contextPt2pt = MPI.UNDEFINED;
        this.contextColls = MPI.UNDEFINED;
        this.name = "";
        this.attributes = null;
    }

    /* Constructor used to create the rest of communicators (both Intracomm and Intercomm) */
    Comm(Device device, Group group, int context)
    {
        this.device = device;
        this.group = group;
        this.contextPt2pt = context;
        this.contextColls = context + 1;
        this.name = "";
        this.attributes = new ConcurrentHashMap<>();
    }

    /**
     * Tells the device about the two contexts of this communicator, for the processes that communicate in them: a constructor of a
     * communicator calls it, since all those processes create the communicator together ({@link es.udc.gac.fastmpj.xxdev.Device#createContext}).
     */
    void createContexts(es.udc.gac.fastmpj.xxdev.ProcessID[] members)
    {
        this.device.createContext(this.contextPt2pt, members);
        this.device.createContext(this.contextColls, members);
    }

    /**
     * Size of group of this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_SIZE}.
     *
     * @return number of processors in the group of this communicator
     */
    public abstract int Size() throws MPIException;

    /**
     * Rank of this process in group of this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_RANK}.
     *
     * @return rank of the calling process in the group of this communicator
     */
    public abstract int Rank() throws MPIException;


    /**
     * Return group associated with a communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_GROUP}.
     *
     * @return group corresponding to this communicator
     */
    public abstract Group Group() throws MPIException;

    /**
     * Duplicate this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_DUP}.
     * <p>
     * The new communicator is "congruent" to the old one, but has a
     * different context.
     *
     * @return copy of this communicator
     */
    @Override
    public Object clone() throws MPIException
    {
        checkComm("clone");
        /* This method should be over-written in Intracomm, Intercomm, Cartcomm
         * and Graphcomm subclasses */
        return this;
    }

    /**
     * Destroy this communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_FREE}.
     * <p>
     * An explicitly called Free method is required rather than an implicitly called
     * finalize method, because MPI COMM FREE is a collective operation. We cannot
     * assume that the Java garbage collector will call a finalize method synchronously
     * on all processors.
     */
    public void Free() throws MPIException
    {
        checkComm("Free");

        if(this == MPI.COMM_WORLD || this == MPI.COMM_SELF)
            throw error(new MPIErrComm("Error in Free() method: MPI.COMM_WORLD and MPI.COMM_SELF cannot be freed."));
        if(this.device != null && this.contextPt2pt != MPI.UNDEFINED)
        {
            this.device.freeContext(this.contextPt2pt);
            this.device.freeContext(this.contextColls);
        }

        this.group = MPI.GROUP_NULL;
        this.device = null;
        this.name = null;
        this.attributes = null;
    }

    /**
     * Replaces comparision with {@code MPI.COMM_NULL}.
     *
     * @return true if the communicator object has been freed, false otherwise
     */
    public boolean Is_null()
    {
        if(this.group == MPI.GROUP_NULL)
            return true;

        return false;
    }

    /**
     * Abort MPI.
     * <p>
     * Java binding of the MPI operation {@code MPI_ABORT}.
     * <p>
     * The MPI standard says: the process calling MPI_Abort must be a member of the
     * communicator passed in. If the communicator is invalid or the process is not a
     * member of the communicator, MPI_Abort is called on MPI_COMM_WORLD.
     * <p>
     * The whole job is aborted: this process ends at once, without {@code MPI.Finalize} (which would wait for
     * the others), and the runtime kills the other processes. The job ends with {@code errorcode} as its exit
     * code, or with 1 if that would look like a success (a multiple of 256).
     *
     * @param errorcode error code for Unix or POSIX environments
     */
    public void Abort(int errorcode) throws MPIException
    {
        if(this == MPI.COMM_NULL)
            MPI.COMM_WORLD.Abort(errorcode);
        else if(!this.Group().inGroup(Rank()))
            MPI.COMM_WORLD.Abort(errorcode);
        else
        {
            int status = (errorcode & 0xFF) == 0 ? 1 : errorcode;

            System.err.println("Abort(" + errorcode + ") was called by rank " + MPI.COMM_WORLD.Rank() + ": the job is aborted and this process exits with code " + (status & 0xFF));
            System.out.flush();
            System.err.flush();
            System.exit(status);
        }
    }

    /**
     * Sets the print name for a communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_SET_NAME}.
     *
     * @param name Name of the communicator
     */
    public void Set_name(String name) throws MPIException
    {
        this.name = name;
    }

    /**
     * Return the print name from the communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_GET_NAME}.
     * <p>
     * The three predefined communicators will have predefined names associated
     * with them. Thus, the names of MPI.COMM_WORLD, MPI.COMM_SELF and MPI.COMM_NULL
     * will have the default of MPI.COMM_WORLD, MPI.COMM_SELF and  MPI.COMM_NULL
     *
     * @return Name of the communicator
     */
    public String Get_name() throws MPIException
    {
        return this.name;
    }

    /**
     * Retrieves attribute value by key.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_GET_ATTR}.
     * <p>
     * Retrieves attribute value by key. The call is erroneous if there is no key with
     * value keyval. On the other hand, the call is correct if the key value exists,
     * but no attribute is attached on comm for that key; in such case, the call returns null
     *
     * @param key key value
     * @return attribute value or null if no attribute is associated with the key
     */
    public Object Get_attr(Keyval key) throws MPIException
    {
        if(key == null || !key.isValid())
              throw error(new MPIErrArg("Error in Get_attr() method: Invalid keyval  <"+ key +">"));

        return this.attributes("Get_attr").get(key);
    }

    /**
     * Retrieves the value of an attribute that the implementation predefines.
     * <p>
     * Java binding of the MPI operation {@code MPI_ATTR_GET}. It is the only caching operation of mpiJava 1.2 (5.7).
     * <p>
     * The predefined attributes are attached to {@code MPI.COMM_WORLD} (MPI-1.3, 7.1.2), so any other communicator
     * gives null ({@code flag = false} in C), as {@code Get_attr} does for a key without a value. An integer that is not
     * one of the predefined keys does not exist, which is an error. {@code MPI.UNIVERSE_SIZE} and the keys that
     * {@code MPI.Comm_create_keyval} makes are objects of the class {@code Keyval}, an extension of FastMPJ (MPI-2),
     * and are read with {@code Get_attr}.
     *
     * @param keyval one of the key values predefined by the implementation: {@code MPI.TAG_UB}, {@code MPI.HOST}, {@code MPI.IO} or {@code MPI.WTIME_IS_GLOBAL}
     * @return attribute value (an {@code Integer}, or a {@code Boolean} for {@code MPI.WTIME_IS_GLOBAL}), or null if the attribute is not attached to this communicator
     */
    public Object Attr_get(int keyval) throws MPIException
    {
        checkComm("Attr_get");

        switch(keyval)
        {
            case MPI.TAG_UB:
                return this.Get_attr(MPI.TAG_UB_KEYVAL);

            case MPI.HOST:
                return this.Get_attr(MPI.HOST_KEYVAL);

            case MPI.IO:
                return this.Get_attr(MPI.IO_KEYVAL);

            case MPI.WTIME_IS_GLOBAL:
                return this.Get_attr(MPI.WTIME_IS_GLOBAL_KEYVAL);

            default:
                throw error(new MPIErrArg("Error in Attr_get() method: <"+keyval+"> is not one of the key values that the implementation predefines (MPI.TAG_UB, MPI.HOST, MPI.IO and MPI.WTIME_IS_GLOBAL)."));
        }
    }

    /**
     * Deletes an attribute value associated with a key on a communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_DELETE_ATTR}.
     *
     * @param key the key value of the deleted attribute
     */
    public void Delete_attr(Keyval key) throws MPIException
    {
        /* The keys of TAG_UB, HOST, IO and WTIME_IS_GLOBAL are not visible to the user (they are int keys for Attr_get only), so they cannot be deleted either */
        if(key == MPI.UNIVERSE_SIZE)
            throw error(new MPIErrArg("Error in Delete_attr() method: Permanent attributes may not be deleted"));

        Map<Keyval,Object> attributes = this.attributes("Delete_attr");

        if(!attributes.containsKey(key))
              throw error(new MPIErrArg("Error in Delete_attr() method: Invalid keyval  <"+ key +">"));

        attributes.remove(key);
    }

    /**
     * Stores attribute value associated with a key.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_SET_ATTR}.
     * <p>
     * If the value is already present, then the outcome is as if Comm.Delete_attr()
     * was first called to delete the previous value, and a new value was next stored
     *
     * @param key key value, as returned by MPI.Comm_create_keyval
     * @param attribute_val attribute value to store
     */
    public void Set_attr(Keyval key, Object attribute_val) throws MPIException
    {
        Map<Keyval,Object> attributes = this.attributes("Set_attr");

        if(attributes.containsKey(key))
              this.Delete_attr(key);

        attributes.put(key, attribute_val);
    }

    /* A communicator that is null or has been freed has no attributes, and asking for them is an error */
    private Map<Keyval,Object> attributes(String method) throws MPIException
    {
        checkComm(method);

        return this.attributes;
    }

    /* MPI-1.3 7.3: a null communicator in a call is an MPI_ERR_COMM, and a communicator that has been freed is MPI.COMM_NULL (5.4.3) */
    final void checkComm(String method) throws MPIException
    {
        if(this.group == MPI.GROUP_NULL)
            throw error(new MPIErrComm("Error in " + method + "() method: the communicator is MPI.COMM_NULL or has been freed."));
    }

    /**
     * Test if this communicator is an inter-communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_TEST_INTER}.
     *
     * @return {@code true} if this is an inter-communicator, {@code false} otherwise
     */
    public boolean Test_inter() throws MPIException
    {
        checkComm("Test_inter");
        return intercomm;
    }

    /**
     * Compare two communicators.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_COMPARE}.
     * <p>
     * {@code MPI.IDENT} results if the {@code comm1} and {@code comm2}
     * are references to the same object (ie, if {@code comm1 == comm2}).
     * {@code MPI.CONGRUENT} results if the underlying groups are identical
     * but the communicators differ by context.
     * {@code MPI.SIMILAR} results if the underlying groups are similar
     * but the communicators differ by context.
     * {@code MPI.UNEQUAL} results otherwise.
     *
     * @param comm1 first communicator
     * @param comm2 second communicator
     * @return result
     */
    public static int Compare(Comm comm1, Comm comm2) throws MPIException
    {
        if(comm1 == null || comm2 == null)
            throw new MPIErrComm("Error in Comm.Compare() method: a communicator is null.");

        comm1.checkComm("Compare");
        comm2.checkComm("Compare");

        if(comm1.intercomm == false && comm2.intercomm == true)
            return MPI.UNEQUAL;

        if(comm1.intercomm == true && comm2.intercomm == false)
            return MPI.UNEQUAL;

        if(comm1 == comm2)
            return MPI.IDENT;

        if(comm1.intercomm == false && comm2.intercomm == false)
        {
            int val = 0;
            val = Group.Compare(comm1.group, comm2.group);

            if (val == MPI.IDENT)
            {
                if (comm1.contextPt2pt == comm2.contextPt2pt && comm1.contextColls == comm2.contextColls)
                    return MPI.IDENT;
                else
                    return MPI.CONGRUENT;
            }
            else if(val == MPI.SIMILAR)
                return MPI.SIMILAR;
        }
        else
        {
            int val1, val2;
            Intercomm icomm1 = (Intercomm) comm1;
            Intercomm icomm2 = (Intercomm) comm2;
            val1 = Group.Compare(icomm1.Group(), icomm2.Group());
            val2 = Group.Compare(icomm1.Remote_group(), icomm2.Remote_group());

            if (val1 == MPI.IDENT && val2 == MPI.IDENT)
            {
                if ((icomm1.getContextPt2pt() == icomm2.getContextPt2pt()) &&
                        (icomm1.getContextColls() == icomm2.getContextColls()))
                    return MPI.IDENT;
                else
                    return MPI.CONGRUENT;
            }
            else if (val1 == MPI.SIMILAR && val2 == MPI.SIMILAR)
                return MPI.SIMILAR;
        }
        return MPI.UNEQUAL;
    }

    /**
     * Creates an inter-communicator from two intra-communicators.
     * <p>
     * Java binding of the MPI operation {@code MPI_INTERCOMM_CREATE}.
     * <p>
     * This operation is defined as a method on the "peer intra-communicator",
     * making it analogous to a {@code Send} or {@code Recv} communication
     * with the remote group leader.
     * <p>
     * The MPI 1.2 standard contains two mutually exclusive comments on the input
     * intra-communicators. One says that their respective groups must be disjoint;
     * the other that the leaders can be the same process.
     *
     * @param local_intracomm local intra-communicator
     * @param local_leader rank of local group leader in {@code local_intracomm}
     * @param remote_leader rank of remote group leader in this intra-communicator
     * @param tag "safe" tag
     * @return new inter-communicator
     */
    public Intercomm Create_intercomm(Comm local_intracomm, int local_leader,
                                        int remote_leader, int tag) throws MPIException
    {
        if(local_intracomm == null || local_intracomm.Is_null() || local_intracomm.intercomm == true)
            throw error(new MPIErrComm("Error in Comm.Create_intercomm() method: The local communicator should be an intra-communicator."));

        if(this.intercomm == true)
            throw error(new MPIErrComm("Error in Comm.Create_intercomm() method: The peer communicator should be an intra-communicator."));

        if(local_leader < 0 || local_leader >= local_intracomm.Size())
            throw error(new MPIErrRank("Error in Comm.Create_intercomm() method: "+
                    "local leader <"+local_leader+"> is not a rank of the local intra-communicator."));

        Group localGroup = local_intracomm.Group();
        boolean leader = local_intracomm.Rank() == local_leader;

        /* The peer communicator is only used by the leaders (MPI-1.3 5.6.2: significant only at local_leader), so the other processes may give MPI.COMM_NULL */
        if(leader)
            checkComm("Create_intercomm");

        /* The context has to be new for the processes of both groups: the highest of the proposals of all of them */
        int[] proposal = {Comm.getNextContextID(localGroup)};
        int[] localContext = new int[1];
        /* It is not an inter-communicator (checked above), so it is an intra-communicator, the only kind that has collective operations */
        Intracomm local = (Intracomm) local_intracomm;

        local.Allreduce(proposal, 0, localContext, 0, 1, MPI.INT, MPI.MAX);

        /* header = {size of the group, context}; the leaders are the only ones that use the peer communicator and talk to each other */
        int[] header = new int[2];
        int[] remoteRanks = null;

        if(leader)
        {
            if(remote_leader < 0 || remote_leader >= this.group.Size())
                throw error(new MPIErrRank("Error in Comm.Create_intercomm() method: "+
                        "remote leader <"+remote_leader+"> is not a rank of the peer communicator."));

            int[] myHeader = {localGroup.Size(), localContext[0]};
            int[] myRanks = localGroup.getGroupRanks();
            int[] remoteHeader = new int[2];

            Request sent = this.Isend(myHeader, 0, 2, MPI.INT, remote_leader, tag);
            this.Recv(remoteHeader, 0, 2, MPI.INT, remote_leader, tag);
            sent.Wait();

            remoteRanks = new int[remoteHeader[0]];
            sent = this.Isend(myRanks, 0, myRanks.length, MPI.INT, remote_leader, tag);
            this.Recv(remoteRanks, 0, remoteRanks.length, MPI.INT, remote_leader, tag);
            sent.Wait();

            header = remoteHeader;
        }

        local.Bcast(header, 0, 2, MPI.INT, local_leader);

        if(!leader)
            remoteRanks = new int[header[0]];

        local.Bcast(remoteRanks, 0, remoteRanks.length, MPI.INT, local_leader);

        ProcessID remotePids[] = new ProcessID[remoteRanks.length];

        for(int i=0;i<remoteRanks.length;i++)
            remotePids[i] = new ProcessID(remoteRanks[i]);

        Group remoteGroup = new Group(remotePids, MPI.UNDEFINED);

        /* Local and remote groups must be disjoint */
        if(Group.Intersection(localGroup, remoteGroup) != MPI.GROUP_EMPTY)
            throw error(new MPIErrGroup("Error in Comm.Create_intercomm() method: "+
                    "Local and remote groups must be disjoint."));

        int context = Math.max(localContext[0], header[1]);

        Comm.setNextContextID(context);

        int remoteLeaderInGroup = leader ? remoteGroup.rankOf(this.group.getPids()[remote_leader].getRank()) : MPI.UNDEFINED;

        return local_intracomm.passErrhandlerTo(new Intercomm(this, local, remoteGroup, local_leader, remoteLeaderInGroup, context));
    }

    /* POINT-TO-POINT OPERATIONS */

    /**
     * Start a standard mode, nonblocking send.
     * <p>
     * Java binding of the MPI operation {@code MPI_ISEND}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return communication request
     */
    public Request Isend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Isend");
        checkTag("Isend", tag, false);
        return isend(buf, offset, count, datatype, dest, tag, contextPt2pt);
    }

    Request isend(Object buf, int offset, int count, Datatype datatype, int dest, int tag, int context) throws MPIException
    {
        checkBuffer("Isend", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return Request.completed(Status.nullProcess());

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Isend() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Isend() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            es.udc.gac.fastmpj.xxdev.Request request = this.device.isend(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, context);
            return new mpi.Request(request, this.group);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Start a synchronous mode, nonblocking send.
     * <p>
     * Java binding of the MPI operation {@code MPI_ISSEND}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return communication request
     */
    public Request Issend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Issend");
        checkTag("Issend", tag, false);
        return issend(buf, offset, count, datatype, dest, tag, contextPt2pt);
    }

    Request issend(Object buf, int offset, int count, Datatype datatype, int dest, int tag, int context) throws MPIException
    {
        checkBuffer("Issend", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return Request.completed(Status.nullProcess());

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Issend() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Issend() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            es.udc.gac.fastmpj.xxdev.Request request = this.device.issend(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, context);
            return new mpi.Request(request, this.group);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Start a nonblocking receive.
     * <p>
     * Java binding of the MPI operation {@code MPI_IRECV}.
     * <p>
     * Further comments as for {@code Recv}.
     *
     * @param buf receive buffer array
     * @param offset initial offset in receive buffer
     * @param count number of items in receive buffer
     * @param datatype datatype of each item in receive buffer
     * @param source rank of source
     * @param tag message tag
     * @return communication request
     */
    public Request Irecv(Object buf,int offset, int count, Datatype datatype, int source,int tag) throws MPIException
    {
        checkComm("Irecv");
        checkTag("Irecv", tag, true);
        return irecv(buf, offset, count, datatype, source, tag, contextPt2pt);
    }

    Request irecv(Object buf,int offset, int count, Datatype datatype, int source, int tag, int context) throws MPIException
    {
        checkBuffer("Irecv", buf, offset, count, datatype);

        if (source == MPI.PROC_NULL)
            return Request.completed(Status.nullProcess());

        if (source < 0 && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Irecv() method: requested negative message source <"+source+">."));

        if (source >= this.group.Size() && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Irecv() method: requested message source <"+source+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            ProcessID pid;

            if(source == MPI.ANY_SOURCE)
                pid = Device.ANY_PID;
            else
                pid = this.group.getPids()[source];

            Landing landing = landing(buf, offset, count, datatype);
            es.udc.gac.fastmpj.xxdev.Request request = this.device.irecv(landing == null ? buf : landing.elements, landing == null ? offset : 0, count*datatype.Size(), pid, tag, context, null);
            mpi.Request received = new mpi.Request(request, this.group);

            received.setCompletion(landing);

            return received;
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Blocking send operation.
     * <p>
     * Java binding of the MPI operation {@code MPI_SEND}.
     * <p>
     * The actual argument associated with {@code buf} must be
     * one-dimensional array.  The value {@code offset} is a subscript in
     * this array, defining the position of the first item of the message.
     * <p>
     * If the {@code datatype} argument represents an MPI basic type, its
     * value must agree with the element type of {@code buf}---either
     * a primitive type or class type (object).  If the
     * {@code datatype} argument represents an MPI derived type, its
     * <em>base type</em> must agree with the element type of {@code buf}.
     * <p>
     * If a data type has {@code MPI.OBJECT} as its base type, the objects in the
     * buffer will be transparently serialized and unserialized inside the
     * communication operations.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     */
    public void Send(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Send");
        checkTag("Send", tag, false);
        send(buf, offset, count, datatype, dest, tag, contextPt2pt);
    }

    void send(Object buf, int offset, int count, Datatype datatype, int dest, int tag, int context) throws MPIException
    {
        checkBuffer("Send", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return;

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Send() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Send() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            this.device.send(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, context);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Send in synchronous mode.
     * <p>
     * Java binding of the MPI operation {@code MPI_SSEND}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     */
    public void Ssend(Object buf, int offset, int count, Datatype datatype, int dest, int tag)  throws MPIException
    {
        checkComm("Ssend");
        checkTag("Ssend", tag, false);
        ssend(buf, offset, count, datatype, dest, tag, contextPt2pt);
    }

    void ssend(Object buf, int offset, int count, Datatype datatype, int dest, int tag, int context) throws MPIException
    {
        checkBuffer("Ssend", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return;

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Ssend() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Ssend() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            this.device.ssend(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, context);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Blocking receive operation.
     * <p>
     * Java binding of the MPI operation {@code MPI_RECV}.
     * <p>
     * The actual argument associated with {@code buf} must be
     * one-dimensional array. The value {@code offset} is a subscript in
     * this array, defining the position into which the first item of the
     * incoming message will be copied.
     * <p>
     * If the {@code datatype} argument represents an MPI basic type, its
     * value must agree with the element type of {@code buf}---either
     * a primitive type or class type (object).  If the
     * {@code datatype} argument represents an MPI derived type, its
     * <em>base type</em> must agree with the element type of {@code buf}
     *
     * @param buf receive buffer array
     * @param offset initial offset in receive buffer
     * @param count number of items in receive buffer
     * @param datatype datatype of each item in receive buffer
     * @param source rank of source
     * @param tag message tag
     * @return status object
     */
    public Status Recv(Object buf, int offset, int count, Datatype datatype, int source, int tag) throws MPIException
    {
        checkComm("Recv");
        checkTag("Recv", tag, true);
        return recv(buf, offset, count, datatype, source, tag, contextPt2pt);
    }

    Status recv(Object buf, int offset, int count, Datatype datatype, int source, int tag, int context) throws MPIException
    {
        checkBuffer("Recv", buf, offset, count, datatype);

        if (source == MPI.PROC_NULL)
            return Status.nullProcess();

        if (source < 0 && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Recv() method: requested negative message source <"+source+">."));

        if (source >= this.group.Size() && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Recv() method: requested message source <"+source+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            ProcessID pid;

            if(source == MPI.ANY_SOURCE)
                pid = Device.ANY_PID;
            else
                pid = this.group.getPids()[source];

            Landing landing = landing(buf, offset, count, datatype);
            es.udc.gac.fastmpj.xxdev.Status statusAux = this.device.recv(landing == null ? buf : landing.elements, landing == null ? offset : 0, count*datatype.Size(), pid, tag, context);
            Status status = new mpi.Status(this.group.rankOf(statusAux.getSource().getRank()),statusAux.getTag(),statusAux.getBytes(),statusAux.getNumObj());

            if(landing != null)
                landing.complete(status);

            Request.landFreed();

            return status;
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Start a ready mode, nonblocking send.
     * <p>
     * Java binding of the MPI operation {@code MPI_IRSEND}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return communication request
     */
    public Request Irsend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Irsend");
        checkTag("Irsend", tag, false);
        checkBuffer("Irsend", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return Request.completed(Status.nullProcess());

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Irsend() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Irsend() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            es.udc.gac.fastmpj.xxdev.Request request = this.device.isend(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, contextPt2pt);
            return new mpi.Request(request, this.group);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Send in ready mode.
     * <p>
     * Java binding of the MPI operation {@code MPI_RSEND}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     */
    public void Rsend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Rsend");
        checkTag("Rsend", tag, false);
        checkBuffer("Rsend", buf, offset, count, datatype);

        if (dest == MPI.PROC_NULL)
            return;

        if (dest < 0)
            throw error(new MPIErrRank("Error in Comm.Rsend() method: requested negative message destination <"+dest+">."));

        if (dest >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm.Rsend() method: requested message destination <"+dest+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            this.device.send(outgoing(buf, offset, count, datatype), outgoingOffset(offset, datatype), count*datatype.Size(), this.group.getPids()[dest], tag, contextPt2pt);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Start a buffered mode, nonblocking send.
     * <p>
     * Java binding of the MPI operation {@code MPI_IBSEND}.
     * <p>
     * Further comments as for {@code Isend}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return communication request
     */
    public Request Ibsend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Ibsend");
        checkTag("Ibsend", tag, false);
        checkBuffer("Ibsend", buf, offset, count, datatype);
        checkPeer("Ibsend", dest, false);

        if (dest == MPI.PROC_NULL)
            return Request.completed(Status.nullProcess());

        BufferMPI attached = attachedBufferFor("Ibsend", datatype);
        BufferMPI.Block block = null;
        boolean started = false;

        try
        {
            datatype.checkBounds(buf, offset, count);

            int elements = count * datatype.Size();
            Object storage;

            if(attached.isBytes())
            {
                /* The array of bytes only gives the space, and the message waits in an array of its own, in the type it has: the size is known when the elements are copied */
                storage = datatype.createArray(count);
                datatype.gather(buf, offset, count, storage, 0);
            }
            else
                storage = attached.getArray();

            block = reserveBufferedSend("Ibsend", attached, storage, elements, datatype);

            int start = attached.isBytes() ? 0 : block.start;

            if(!attached.isBytes())
                datatype.gather(buf, offset, count, storage, start);

            es.udc.gac.fastmpj.xxdev.Request request = this.device.isend(storage, start, elements, this.group.getPids()[dest], tag, contextPt2pt);

            attached.attach(block, request);
            started = true;

            /*
             * The send of a message that needs the rendezvous protocol only ends when the receiver posts its receive, but the completion of a buffered
             * send is local and must not depend on it (MPI-1.3 3.7.3). The message is copied, so the request is complete now; the device goes on with
             * the message and the buffer keeps its part until the device has delivered it (see BufferMPI.reserve and BufferMPI.drain).
             */
            return Request.completed(new Status(Rank(), tag, 0));
        }
        catch (MPIException e)
        {
            throw error(e);
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
        finally
        {
            if(!started && block != null)
                attached.release(block);
        }
    }

    /* The buffer that MPI.Buffer_attach gave to the buffered sends, which must exist and hold elements of the type of the message */
    private BufferMPI attachedBufferFor(String method, Datatype datatype) throws MPIException
    {
        BufferMPI attached = MPI.getBuffer();

        if(attached == null)
            throw error(new MPIErrBuffer("Error in Comm." + method + "() method: there is no buffer attached for buffered sends."));

        /* A BufferMPI holds the elements of the message, so what has to agree is the basic type, not the derived type of the message */
        if(!attached.isBytes() && attached.getDatatype().getElementType() != datatype.getElementType())
            throw error(new MPIErrBuffer("Incorrect datatype of the attached buffer in buffered send."));

        return attached;
    }

    /*
     * Each buffered send keeps its own part of the buffer until the device has delivered it (MPI-1.3 3.6), so a message that does not fit in what is free is an error.
     * The caller releases the block if the send does not start.
     */
    private BufferMPI.Block reserveBufferedSend(String method, BufferMPI attached, Object storage, int elements, Datatype datatype) throws MPIException
    {
        long needed = attached.isBytes() ? BufferMPI.messageSize(storage, elements, datatype) : elements;
        BufferMPI.Block block = attached.reserve(needed);

        if(block == null)
            throw new MPIErrBuffer("Error in Comm." + method + "() method: there is no room for "+needed+(attached.isBytes() ? " bytes" : " consecutive elements")+" in the attached buffer, which has "+
                    Array.getLength(attached.getArray())+" and does not free the parts of the buffered sends that have not been delivered.");

        return block;
    }

    /**
     * Send in buffered mode.
     * <p>
     * Java binding of the MPI operation {@code MPI_BSEND}.
     * <p>
     * This operation copies message into a buffer specified by
     * MPI.Buffer_attach operation, and then sends using the standard mode of
     * communication. Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     */
    public void Bsend(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Bsend");
        checkTag("Bsend", tag, false);
        checkBuffer("Bsend", buf, offset, count, datatype);
        checkPeer("Bsend", dest, false);

        if (dest == MPI.PROC_NULL)
            return;

        Ibsend(buf, offset, count, datatype, dest, tag);
    }

    /**
     * Check if there is an incoming message matching the pattern specified.
     * <p>
     * Java binding of the MPI operation {@code MPI_IPROBE}.
     * <p>
     * If such a message is currently available, a status object
     * similar to the return value of a matching {@code Recv} operation
     * is returned.
     * Otherwise a null reference is returned.
     *
     * @param source source rank
     * @param tag tag value
     * @return status object or null reference
     */
    public Status Iprobe(int source, int tag) throws MPIException
    {
        checkComm("Iprobe");
        checkTag("Iprobe", tag, true);
        if (source < 0 && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Iprobe() method: requested negative message source <"+source+">."));

        if (source >= this.group.Size() && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Iprobe() method: requested message source <"+source+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            ProcessID pid;

            if(source == MPI.ANY_SOURCE)
                pid = Device.ANY_PID;
            else
                pid = this.group.getPids()[source];

            es.udc.gac.fastmpj.xxdev.Status statusAux = this.device.iprobe(pid, tag, contextPt2pt);

            if(statusAux != null)
                return new mpi.Status(this.group.rankOf(statusAux.getSource().getRank()),statusAux.getTag(),statusAux.getBytes(),statusAux.getNumObj());
            else
                return null;
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Wait until there is an incoming message matching the pattern specified.
     * <p>
     * Java binding of the MPI operation {@code MPI_PROBE}.
     * <p>
     * Returns a status object similar to the return value of a matching
     * {@code Recv} operation.
     *
     * @param source source rank
     * @param tag tag value
     * @return status object or null reference
     */
    public Status Probe(int source, int tag) throws MPIException
    {
        checkComm("Probe");
        checkTag("Probe", tag, true);
        if (source < 0 && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Probe() method: requested negative message source <"+source+">."));

        if (source >= this.group.Size() && source != MPI.ANY_SOURCE)
            throw error(new MPIErrRank("Error in Comm.Probe() method: requested message source <"+source+"> " +
                    "does not exist in communicator of size <"+this.group.Size()+">."));

        try
        {
            ProcessID pid;

            if(source == MPI.ANY_SOURCE)
                pid = Device.ANY_PID;
            else
                pid = this.group.getPids()[source];

            es.udc.gac.fastmpj.xxdev.Status statusAux = this.device.probe(pid, tag, contextPt2pt);
            return new mpi.Status(this.group.rankOf(statusAux.getSource().getRank()),statusAux.getTag(),statusAux.getBytes(),statusAux.getNumObj());
        }
        catch (XxDevException e)
        {
            throw error(MPIException.of(e));
        }
    }

    /**
     * Execute a blocking send and receive operation.
     * <p>
     * Java binding of the MPI operation {@code MPI_SENDRECV}.
     * <p>
     * Further comments as for {@code Send} and {@code Recv}.
     *
     * @param sendbuf send buffer array
     * @param sendoffset initial offset in send buffer
     * @param sendcount number of items to send
     * @param sendtype datatype of each item in send buffer
     * @param dest rank of destination
     * @param sendtag send tag
     * @param recvbuf receive buffer array
     * @param recvoffset initial offset in receive buffer
     * @param recvcount number of items in receive buffer
     * @param recvtype datatype of each item in receive buffer
     * @param source rank of source
     * @param recvtag receive tag
     * @return status object
     */
    public Status Sendrecv(Object sendbuf, int sendoffset, int sendcount,
            Datatype sendtype, int dest,
            int sendtag, Object recvbuf, int recvoffset,
            int recvcount, Datatype recvtype,
            int source, int recvtag) throws MPIException
    {
        checkComm("Sendrecv");
        checkTag("Sendrecv", sendtag, false);
        checkTag("Sendrecv", recvtag, true);
        /* The receive is posted first, so both buffers are checked before: a send that is wrong must not leave a receive that nobody is going to wait for */
        checkBuffer("Sendrecv", sendbuf, sendoffset, sendcount, sendtype);
        checkBuffer("Sendrecv", recvbuf, recvoffset, recvcount, recvtype);

        Status status = null;
        Request recvRequest = Irecv(recvbuf, recvoffset, recvcount, recvtype, source, recvtag);
        Request sendRequest = Isend(sendbuf, sendoffset, sendcount, sendtype, dest, sendtag);
        status = recvRequest.Wait();
        sendRequest.Wait();

        return status;
    }

    /**
     * Execute a blocking send and receive operation, receiving message
     * into send buffer.
     * <p>
     * Further comments as for {@code Send} and {@code Recv}.
     *
     * @param buf buffer array
     * @param offset initial offset in buffer
     * @param count number of items to send
     * @param datatype datatype of each item in buffer
     * @param dest rank of destination
     * @param sendtag send tag
     * @param source rank of source
     * @param recvtag receive tag
     * @return status object
     */
    public Status Sendrecv_replace(Object buf, int offset, int count,
            Datatype datatype, int dest,
            int sendtag, int source, int recvtag) throws MPIException
    {
        checkComm("Sendrecv_replace");
        checkTag("Sendrecv_replace", sendtag, false);
        checkTag("Sendrecv_replace", recvtag, true);
        /*
         * A message sent with the rendezvous protocol is read from the buffer after Isend returns, while the receive
         * already writes into it, so what is sent is a copy. A type that is not dense is copied by Isend itself.
         */
        Request request;

        checkBuffer("Sendrecv_replace", buf, offset, count, datatype);

        if(datatype.isDense())
        {
            Object copy = datatype.createArray(count);
            System.arraycopy(buf, offset, copy, 0, count * datatype.Size());
            request = Isend(copy, 0, count, datatype, dest, sendtag);
        }
        else
            request = Isend(buf, offset, count, datatype, dest, sendtag);

        Status status = Recv(buf, offset, count, datatype, source, recvtag);
        request.Wait();

        return status;
    }

    /**
     * Creates a persistent communication request for a standard mode send.
     * <p>
     * Java binding of the MPI operation {@code MPI_SEND_INIT}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return persistent communication request
     */
    public Prequest Send_init(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Send_init");
        checkTag("Send_init", tag, false);
        checkBuffer("Send_init", buf, offset, count, datatype);
        checkPeer("Send_init", dest, false);

        Prequest_Send preq = new Prequest_Send(buf, offset, count, datatype, dest, tag, this);
        return preq;
    }

    /**
     * Creates a persistent communication request for a synchronous mode send.
     * <p>
     * Java binding of the MPI operation {@code MPI_SSEND_INIT}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return persistent communication request
     */
    public Prequest Ssend_init(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Ssend_init");
        checkTag("Ssend_init", tag, false);
        checkBuffer("Ssend_init", buf, offset, count, datatype);
        checkPeer("Ssend_init", dest, false);

        Prequest_Ssend preq = new Prequest_Ssend(buf, offset, count, datatype, dest, tag, this);
        return preq;
    }

    /**
     * Creates a persistent communication request for a ready mode send.
     * <p>
     * Java binding of the MPI operation {@code MPI_RSEND_INIT}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return persistent communication request
     */
    public Prequest Rsend_init(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Rsend_init");
        checkTag("Rsend_init", tag, false);
        checkBuffer("Rsend_init", buf, offset, count, datatype);
        checkPeer("Rsend_init", dest, false);

        Prequest_Rsend preq = new Prequest_Rsend(buf, offset, count, datatype, dest, tag, this);
        return preq;
    }

    /**
     * Creates a persistent communication request for a buffered mode send.
     * <p>
     * Java binding of the MPI operation {@code MPI_BSEND_INIT}.
     * <p>
     * Further comments as for {@code Send}.
     *
     * @param buf send buffer array
     * @param offset initial offset in send buffer
     * @param count number of items to send
     * @param datatype datatype of each item in send buffer
     * @param dest rank of destination
     * @param tag message tag
     * @return persistent communication request
     */
    public Prequest Bsend_init(Object buf, int offset, int count, Datatype datatype, int dest, int tag) throws MPIException
    {
        checkComm("Bsend_init");
        checkTag("Bsend_init", tag, false);
        checkBuffer("Bsend_init", buf, offset, count, datatype);
        checkPeer("Bsend_init", dest, false);

        Prequest_Bsend preq = new Prequest_Bsend(buf, offset, count, datatype, dest, tag, this);
        return preq;
    }

    /**
     * Creates a persistent communication request for a receive operation.
     * <p>
     * Java binding of the MPI operation {@code MPI_RECV_INIT}.
     * <p>
     * Further comments as for {@code Recv}.
     *
     * @param buf receive buffer array
     * @param offset initial offset in receive buffer
     * @param count number of items in receive buffer
     * @param datatype datatype of each item in receive buffer
     * @param source rank of source
     * @param tag message tag
     * @return persistent communication request
     */
    public Prequest Recv_init(Object buf, int offset, int count, Datatype datatype, int source, int tag) throws MPIException
    {
        checkComm("Recv_init");
        checkTag("Recv_init", tag, true);
        checkBuffer("Recv_init", buf, offset, count, datatype);
        checkPeer("Recv_init", source, true);

        Prequest_Recv preq = new Prequest_Recv(buf, offset, count, datatype, source, tag, this);
        return preq;
    }

    /* PACK OPERATIONS */

    /**
     * Packs message in send buffer {@code inbuf} into space specified in
     * {@code outbuf}.
     * <p>
     * Java binding of the MPI operation {@code MPI_PACK}.
     * <p>
     * The return value is the output value of {@code position} - the
     * inital value incremented by the number of bytes written.
     *
     * @param inbuf input buffer array
     * @param offset initial offset in input buffer
     * @param incount number of items in input buffer
     * @param datatype datatype of each item in input buffer
     * @param outbuf output buffer
     * @param position initial position in output buffer, in bytes
     * @return final position in output buffer, in bytes
     */

    public int Pack(Object inbuf, int offset, int incount, Datatype datatype,
            byte[] outbuf, int position) throws MPIException
    {
        checkComm("Pack");

        checkBuffer("Pack", inbuf, offset, incount, datatype);

        int packedSize=0;

        try
        {
            packedSize = datatype.pack(inbuf, offset, incount, outbuf, position);
        }
        catch (MPIException e)
        {
            throw error(e);
        }
        catch (Exception e)
        {
            throw error(new MPIErrOther(e));
        }
        return position+packedSize;
    }

    /**
     * Unpacks message in receive buffer {@code outbuf} into space specified in
     * {@code inbuf}
     * <p>
     * Java binding of the MPI operation {@code MPI_UNPACK}.
     * <p>
     * The return value is the output value of {@code position} - the
     * inital value incremented by the number of bytes read.
     *
     * @param inbuf input buffer
     * @param position initial position in input buffer
     * @param outbuf output buffer array
     * @param offset initial offset in output buffer, in bytes
     * @param outcount number of items in output buffer
     * @param datatype datatype of each item in output buffer
     * @return final position in input buffer, in bytes
     */
    public int Unpack(byte[] inbuf, int position, Object outbuf,
            int offset, int outcount, Datatype datatype) throws MPIException
    {
        checkComm("Unpack");

        checkBuffer("Unpack", outbuf, offset, outcount, datatype);

        int unpackedSize=0;

        try
        {
            unpackedSize = datatype.unpack(inbuf, position, outbuf, offset, outcount);
        }
        catch (MPIException e)
        {
            throw error(e);
        }
        catch (Exception e)
        {
            throw error(new MPIErrOther(e));
        }
        return position+unpackedSize;
    }

    /**
     * Returns an upper bound on the increment of position effected by pack.
     * <p>
     * Java binding of the MPI operation {@code MPI_PACK_SIZE}.
     * <p>
     * It is an error to call this function if the base type of {@code datatype} is {@code MPI.OBJECT}
     * (mpiJava 1.2 3.13); {@code Pack_size(int, Object[])} gives the size of packed objects.
     *
     * @param incount number of items in input buffer
     * @param datatype datatype of each item in input buffer
     * @return upper bound on size of packed message, in bytes
     */
    public int Pack_size(int incount, Datatype datatype) throws MPIException
    {
        checkComm("Pack_size");
        if(datatype.getElementType() == MPI.OBJECT)
            throw error(new MPIErrType("Error in Pack_size() method: the base type of the datatype is MPI.OBJECT; use Pack_size(int, Object[])."));

        return datatype.packedSize(incount);
    }

    /**
     * Special version of Pack_size for MPI.OBJECT datatype
     *
     * @param incount number of items in input buffer
     * @param obj array of objects to be packed
     * @return upper bound on size of packed message, in bytes
     */
    public int Pack_size(int incount, Object[] obj) throws MPIException
    {
        checkComm("Pack_size");
        Class<?> cl = obj.getClass().getComponentType();

        if(cl.isPrimitive())
            throw error(new MPIErrBuffer("Object is an array of primitive types!!"));

        return ObjectBasicDatatype.packObject(obj, 0, incount).length;
    }

    /* COLLECTIVE OPERATIONS */

    /* PROCESS TOPOLOGIES OPERATIONS */

    /**
     * Returns the type of topology associated with the communicator.
     * <p>
     * Java binding of the MPI operation {@code MPI_TOPO_TEST}.
     * <p>
     * The return value will be one of {@code MPI.GRAPH}, {@code MPI.CART}
     * or {@code MPI.UNDEFINED}.
     *
     * @return topology type of communicator
     */
    public int Topo_test() throws MPIException
    {
        checkComm("Topo_test");
        return MPI.UNDEFINED;
    }

    /* ERROR HANDLERS OPERATIONS */

    /**
     * Associates a new error handler with communicator at the calling process.
     * <p>
     * Java binding of the MPI operation MPI_ERRORHANDLER_SET.
     * <p>
     * The error handler belongs to this communicator and to this process. A communicator that is created from
     * another one has the error handler of the other at that moment, and the two are independent afterwards.
     * <p>
     * With {@code MPI.ERRORS_RETURN}, the default of FastMPJ (the standard says {@code MPI.ERRORS_ARE_FATAL}),
     * an error is an {@code MPIException} that the caller can catch. With {@code MPI.ERRORS_ARE_FATAL} the error
     * is printed and the whole job is aborted with exit code 15, as {@code Abort} does. Only the errors that the
     * communicator itself detects (arguments, devices) are handled: the ones that a {@code Group}, {@code Datatype}
     * or {@code Op} detects on their own are always thrown.
     *
     * @param errhandler new MPI error handler for communicator
     */
    public void Errorhandler_set(Errhandler errhandler) throws MPIException
    {
        checkComm("Errorhandler_set");
        if(errhandler == null)
            throw error(new MPIErrArg("Error in Comm.Errorhandler_set() method: the error handler is null."));

        this.errhandler = errhandler;
    }

    /**
     * Returns the error handler currently associated with the communicator.
     * <p>
     * Java binding of the MPI operation MPI_ERRORHANDLER_GET.
     *
     * @return MPI error handler currently associated with communicator
     */
    public Errhandler Errorhandler_get() throws MPIException
    {
        checkComm("Errorhandler_get");
        return this.errhandler;
    }

    /* The error handler of a communicator that is made from this one (MPI-1.3 7.2: it is inherited from the "parent") */
    final <C extends Comm> C passErrhandlerTo(C child)
    {
        ((Comm) child).errhandler = this.errhandler;

        return child;
    }

    /* The exit code of the job when ERRORS_ARE_FATAL ends it: MPI-1.3 gives no value to the error classes, and FastMPJ has no classes */
    private static final int FATAL_ERROR_CODE = 15;

    /* The tag of a message is between 0 and MPI.TAG_UB (MPI-1.3 3.2.2); a receive or a probe also takes MPI.ANY_TAG */
    private void checkTag(String method, int tag, boolean receives) throws MPIException
    {
        if(tag > MPI.MAX_TAG_VALUE || (tag < 0 && !(receives && tag == MPI.ANY_TAG)))
            throw error(new MPIErrTag("Error in Comm." + method + "() method: the tag <" + tag + "> is not between 0 and MPI.TAG_UB <" + MPI.MAX_TAG_VALUE + ">"
                    + (receives ? " or MPI.ANY_TAG." : ".")));
    }

    /* The destination or the source of a message is a rank of the communicator or MPI.PROC_NULL, and a receive also takes MPI.ANY_SOURCE */
    private void checkPeer(String method, int peer, boolean source) throws MPIException
    {
        if(peer == MPI.PROC_NULL || (source && peer == MPI.ANY_SOURCE))
            return;

        String role = source ? "source" : "destination";

        if(peer < 0)
            throw error(new MPIErrRank("Error in Comm." + method + "() method: requested negative message " + role + " <" + peer + ">."));

        if(peer >= this.group.Size())
            throw error(new MPIErrRank("Error in Comm." + method + "() method: requested message " + role + " <" + peer + "> does not exist in communicator of size <" + this.group.Size() + ">."));
    }

    /**
     * The buffer arguments of a message (mpiJava 1.2 3.2): the buffer is an array whose elements are of the base type of the datatype, and the count items fit in it from the offset.
     * Nothing is done until they are right, so a call that is wrong has not sent or posted anything.
     */
    final void checkBuffer(String method, Object buf, int offset, int count, Datatype datatype) throws MPIException
    {
        if(datatype == null)
            throw error(new MPIErrType("Error in Comm." + method + "() method: the datatype is null."));

        if(buf == null)
            throw error(new MPIErrBuffer("Error in Comm." + method + "() method: buffer argument is null."));

        if(!buf.getClass().isArray())
            throw error(new MPIErrBuffer("Error in Comm." + method + "() method: the buffer argument is not an array, it is a " + buf.getClass().getName() + "."));

        try
        {
            /* A type with no elements sends nothing, so the class of the array does not matter */
            if(datatype.Size() > 0 && !datatype.accepts(buf.getClass().getComponentType()))
                throw new MPIErrType("Error in Comm." + method + "() method: the elements of the buffer are of the class " + buf.getClass().getComponentType().getName()
                        + ", which is not the one of the datatype " + datatype.Get_name() + ".");

            if(count < 0)
                throw new MPIErrCount("Error in Comm." + method + "() method: the count <" + count + "> is negative.");

            if(offset < 0 || offset > Array.getLength(buf))
                throw new MPIErrBuffer("Error in Comm." + method + "() method: the offset <" + offset + "> is not a position of the buffer, which has " + Array.getLength(buf) + " elements.");

            if(datatype.isDense())
            {
                long last = (long) offset + (long) count * datatype.Size();

                if(last > Array.getLength(buf))
                    throw new MPIErrBuffer("Error in Comm." + method + "() method: " + count + " items of the datatype take the elements up to <" + last + "> from the offset <" + offset
                            + ">, and the buffer has " + Array.getLength(buf) + " elements.");
            }
            else
                datatype.checkBounds(buf, offset, count);
        }
        catch(MPIException e)
        {
            throw error(e);
        }
    }

    /* What a message of a type that is not dense needs: the device sends and receives arrays of elements, so a send copies the elements that the items take from the buffer
     * and a receive gets them in an array of its own and puts them where the items go when it completes. A dense type is sent and received in place. */
    private Object outgoing(Object buf, int offset, int count, Datatype datatype) throws MPIException
    {
        if(datatype.isDense())
            return buf;

        try
        {
            datatype.checkBounds(buf, offset, count);

            Object elements = Array.newInstance(buf.getClass().getComponentType(), count * datatype.Size());

            datatype.gather(buf, offset, count, elements, 0);

            return elements;
        }
        catch (MPIException e)
        {
            throw error(e);
        }
    }

    private static int outgoingOffset(int offset, Datatype datatype)
    {
        return datatype.isDense() ? offset : 0;
    }

    private static final class Landing implements Request.Completion
    {
        final Object elements;
        private final Object buf;
        private final int offset;
        private final int count;
        private final Datatype datatype;

        Landing(Object buf, int offset, int count, Datatype datatype)
        {
            this.elements = Array.newInstance(buf.getClass().getComponentType(), count * datatype.Size());
            this.buf = buf;
            this.offset = offset;
            this.count = count;
            this.datatype = datatype;
        }

        @Override
        public void complete(Status status) throws MPIException
        {
            this.datatype.scatter(this.elements, status.Get_elements(this.datatype.getElementType()), this.buf, this.offset, this.count);
        }
    }

    /* Null for a dense type, which is received in place */
    private Landing landing(Object buf, int offset, int count, Datatype datatype) throws MPIException
    {
        if(datatype.isDense())
            return null;

        try
        {
            datatype.checkBounds(buf, offset, count);

            return new Landing(buf, offset, count, datatype);
        }
        catch (MPIException e)
        {
            throw error(e);
        }
    }

    /* What a communicator does with an error that it detects (MPI-1.3 7.2): the job is aborted, or the exception is thrown by the caller of this method */
    final MPIException error(MPIException e)
    {
        if(this.errhandler == MPI.ERRORS_ARE_FATAL)
        {
            System.err.println("MPI error with ERRORS_ARE_FATAL as the error handler of the communicator:");
            e.printStackTrace();
            LOG.log(System.Logger.Level.ERROR, "MPI error with ERRORS_ARE_FATAL: the job is aborted", e);

            Abort(FATAL_ERROR_CODE);
        }

        return e;
    }

      /* CONTEXT RELATED STATIC METHODS */

      /* The contexts of a communicator are the even number given (point-to-point) and the next one (collectives), so every communicator has two of its own */
      static synchronized int getNextContextID(Group group)
      {
          int temp = Comm.contextID;
          temp = temp + 2 * Group.getUniqueRank(group);
          Comm.contextID += 2;
          return temp;
      }

      static synchronized void setNextContextID(int value)
      {
          Comm.contextID = value + 2;
      }

      /* GETTER/SETTERS */

      Group getGroup()
      {
          return this.group;
      }

      void setIntercomm(boolean intercomm)
      {
          this.intercomm = intercomm;
      }

      Device getDevice()
      {
          return this.device;
      }

      int getContextPt2pt() {
          return contextPt2pt;
      }

      int getContextColls() {
          return contextColls;
      }

}
