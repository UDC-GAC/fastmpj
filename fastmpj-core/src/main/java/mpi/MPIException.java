package mpi;

import java.io.NotSerializableException;

import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;

/**
 * The base of the exceptions that MPI operations throw. Each MPI error class has its own subclass, such as {@link MPIErrRank}.
 */
public class MPIException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    /** Creates the exception with no message. */
    public MPIException()
    {
        super();
    }

    /**
     * Creates the exception with a message.
     *
     * @param msg the message
     */
    public MPIException(String msg)
    {
        super(msg);
    }

    /**
     * Creates the exception with the exception that caused it.
     *
     * @param cause the exception that caused it
     */
    public MPIException(Throwable cause)
    {
        super(cause);
    }

    /**
     * Creates the exception with a message and the exception that caused it.
     *
     * @param s the message
     * @param cause the exception that caused it
     */
    public MPIException(String s, Throwable cause)
    {
        super(s, cause);
    }

    /** The exception of a failure of the device: a message that is longer than the receive is {@code MPIErrTruncate}, an object that cannot be serialized is {@code MPIErrType}, and any other failure is {@code MPIErrOther}. */
    static MPIException of(XxDevException failure)
    {
        if(failure instanceof XxDevTruncateException)
            return new MPIErrTruncate(failure);

        if(failure.getCause() instanceof NotSerializableException)
            return new MPIErrType("An object of the buffer is not Serializable: "+failure.getCause().getMessage(), failure);

        return new MPIErrOther(failure);
    }
}
