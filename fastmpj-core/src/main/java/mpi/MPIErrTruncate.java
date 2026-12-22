package mpi;

/**
 * Message truncated on receive: the message is longer than the buffer of the receive.
 * <p>
 * It corresponds to the MPI error class {@code MPI_ERR_TRUNCATE} (MPI-1.3 7.3, mpiJava 1.2 7.3), and it is an {@code MPIException} too.
 */
public class MPIErrTruncate extends MPIException
{
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param msg the message
     */
    public MPIErrTruncate(String msg)
    {
        super(msg);
    }

    /**
     * Creates the exception with the exception that caused it.
     *
     * @param cause the exception that caused it
     */
    public MPIErrTruncate(Throwable cause)
    {
        super(cause);
    }

    /**
     * Creates the exception with a message and the exception that caused it.
     *
     * @param msg the message
     * @param cause the exception that caused it
     */
    public MPIErrTruncate(String msg, Throwable cause)
    {
        super(msg, cause);
    }
}
