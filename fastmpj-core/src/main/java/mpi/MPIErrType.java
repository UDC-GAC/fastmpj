package mpi;

/**
 * Invalid datatype argument: a datatype that is null or that the operation does not accept.
 * <p>
 * It corresponds to the MPI error class {@code MPI_ERR_TYPE} (MPI-1.3 7.3, mpiJava 1.2 7.3), and it is an {@code MPIException} too.
 */
public class MPIErrType extends MPIException
{
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param msg the message
     */
    public MPIErrType(String msg)
    {
        super(msg);
    }

    /**
     * Creates the exception with the exception that caused it.
     *
     * @param cause the exception that caused it
     */
    public MPIErrType(Throwable cause)
    {
        super(cause);
    }

    /**
     * Creates the exception with a message and the exception that caused it.
     *
     * @param msg the message
     * @param cause the exception that caused it
     */
    public MPIErrType(String msg, Throwable cause)
    {
        super(msg, cause);
    }
}
