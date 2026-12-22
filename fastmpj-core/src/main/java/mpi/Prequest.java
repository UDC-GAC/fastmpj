package mpi;

/**
 * A persistent communication request: it describes a send or a receive that is started as many times as needed with {@code Start}.
 */
public abstract class Prequest extends Request
{
    private Object buf;
    private int offset;
    private int count;
    private Datatype datatype;
    private int tag;
    private Comm comm;

    Prequest(Object buf,int offset,int count,Datatype datatype,int tag,Comm comm)
    {
        this.buf = buf;
        this.offset = offset;
        this.count = count;
        this.datatype = datatype;
        this.tag = tag;
        this.comm = comm;
        this.setGroup(comm.getGroup());
    }

    /**
     * Activate a persistent communication request.
     * <p>
     * Java binding of the MPI operation {@code MPI_START}.
     * <p>
     * A communication started with a call to {@code Start} or {@code Startall} is
     * completed by a call to {@code Request.Wait}, {@code Request.Test}, or one
     * of the derived functions.
     * On successful completion the request becomes inactive again. It can be
     * reactivated by a further call to {@code Start}.
     */
    public abstract void Start() throws MPIException;

    /**
     * Activate a list of communication requests.
     * <p>
     * Java binding of the MPI operation {@code MPI_STARTALL}.
     *
     * @param prequests array of persistent communication requests
     */
    public static void Startall(Prequest[] prequests) throws MPIException
    {
        Request.checkRequests("Startall", prequests);

        for (int i = 0; i < prequests.length; i++)
        {
            if (prequests[i] != null)
                prequests[i].Start();
        }
    }

    /**
     * A persistent request is never void (mpiJava 1.2 3.7): it keeps the description of the communication when it is not active.
     *
     * @return always {@code false}
     */
    @Override
    public boolean Is_null() throws MPIException
    {
        return false;
    }

    /* GETTER/SETTERS */
    Object getBuf()
    {
        return buf;
    }

    int getOffset()
    {
        return offset;
    }

    int getCount()
    {
        return count;
    }

    Datatype getDatatype()
    {
        return datatype;
    }

    int getTag()
    {
        return tag;
    }

    Comm getComm()
    {
        return comm;
    }
}
