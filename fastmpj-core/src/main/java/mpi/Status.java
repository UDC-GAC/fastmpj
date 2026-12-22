package mpi;

/**
 * The result of a receive or of a probe: who sent the message, with which tag and how much it carries.
 */
public class Status
{
    /** Rank of the sender in the communicator of the operation. */
    public int source;
    /** Tag of the message. */
    public int tag;
    /**
     * For {@code Waitany}, {@code Testany}, {@code Waitsome} and {@code Testsome}: the position in the array of requests of the request that completed.
     */
    public int index;
    private int bytes;
    /** Number of objects received, when the datatype is {@link MPI#OBJECT}. */
    public int numObj;

    Status()
    {
        this.source = MPI.ANY_SOURCE;
        this.tag = MPI.ANY_TAG;
        /* An empty status counts 0 elements (MPI-1.1 3.7.3); the index is the one that Waitany returns when no request is active */
        this.bytes = 0;
        this.index = MPI.UNDEFINED;
    }

    /* What a receive from MPI.PROC_NULL returns (MPI-1.1 3.11), and what the null process leaves in the status of a send */
    static Status nullProcess()
    {
        return new Status(MPI.PROC_NULL, MPI.ANY_TAG, 0, 0);
    }

    Status(int source, int tag, int bytes)
    {
        this.source = source;
        this.tag = tag;
        this.bytes = bytes;
        this.numObj = 0;
        this.index = 0;
    }

    Status(int source, int tag, int bytes, int numObj)
    {
        this.source = source;
        this.tag = tag;
        this.bytes = bytes;
        this.index = 0;
        this.numObj = numObj;
    }

    /**
     * Gets the number of "top level" elements.
     * <p>
     * Java binding of the MPI operation {@code MPI_GET_COUNT}.
     *
     * @param datatype datatype of each item in receive buffer
     * @return number of received entries (integer)
     */
    public int Get_count(Datatype datatype) throws MPIException
    {
        if(datatype == null)
            throw new MPIErrType("Error in Status.Get_count() method: the datatype is null.");

        if(isObject(datatype))
            return datatype.Size() == 0 ? 0 : (this.numObj % datatype.Size() == 0 ? this.numObj / datatype.Size() : MPI.UNDEFINED);

        if(datatype.getSizeInBytes() == 0)
            return 0;

        if(bytes % datatype.getSizeInBytes() == 0)
            return bytes / datatype.getSizeInBytes();

        return MPI.UNDEFINED;
    }

    /**
     * Retrieve number of basic elements from status.
     * <p>
     * Java binding of the MPI operation {@code MPI_GET_ELEMENTS}.
     *
     * @param datatype datatype used by receive operation
     * @return number of received basic elements (integer)
     */
    public int Get_elements(Datatype datatype) throws MPIException
    {
        if(datatype == null)
            throw new MPIErrType("Error in Status.Get_elements() method: the datatype is null.");

        if(isObject(datatype))
            return this.numObj;

        if(datatype.getSizeInBytes() == 0)
            return 0;

        /* The basic elements that the bytes of the message make, whether or not they are a whole number of items of the type */
        int elementBytes = datatype.getSizeInBytes() / datatype.Size();

        return bytes % elementBytes == 0 ? bytes / elementBytes : MPI.UNDEFINED;
    }

    /* A message of objects counts objects, whatever the type that describes them: MPI.OBJECT or a derived type of it */
    private static boolean isObject(Datatype datatype)
    {
        return datatype == MPI.OBJECT || (datatype instanceof DerivedDatatype && isObject(((DerivedDatatype) datatype).getBaseType()));
    }

    /**
     * Test if communication was cancelled.
     * <p>
     * Java binding of the MPI operation {@code MPI_TEST_CANCELLED}.
     *
     * @return true if the operation was succesfully cancelled, false otherwise
     */
    public boolean Test_cancelled() throws MPIException
    {
        return false;
    }

    /* GETTER/SETTERS */
    void setIndex(int index)
    {
        this.index = index;
    }
}
