package mpi;

/**
 * Invalid buffer pointer: the buffer of a communication is null, is not an array, cannot hold what the operation needs, or the buffer attached for buffered sends cannot be used.
 * <p>
 * It corresponds to the MPI error class {@code MPI_ERR_BUFFER} (MPI-1.3 7.3, mpiJava 1.2 7.3), and it is an {@code MPIException} too.
 */
public class MPIErrBuffer extends MPIException
{
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param msg the message
     */
    public MPIErrBuffer(String msg)
    {
        super(msg);
    }

    /**
     * Creates the exception with the exception that caused it.
     *
     * @param cause the exception that caused it
     */
    public MPIErrBuffer(Throwable cause)
    {
        super(cause);
    }

    /**
     * Creates the exception with a message and the exception that caused it.
     *
     * @param msg the message
     * @param cause the exception that caused it
     */
    public MPIErrBuffer(String msg, Throwable cause)
    {
        super(msg, cause);
    }
}
