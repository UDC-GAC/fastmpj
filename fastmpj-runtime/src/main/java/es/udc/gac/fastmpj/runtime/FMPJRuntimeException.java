package es.udc.gac.fastmpj.runtime;

/**
 * A failure of the runtime. It carries the exit code of the command that ends because of it (see
 * {@link FMPJ}): {@link #EXIT_FAILURE} unless a subclass says otherwise.
 */
public class FMPJRuntimeException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    /** The operation that was asked for failed. */
    public static final int EXIT_FAILURE = 1;

    public FMPJRuntimeException()
      {
            super();
      }

    public FMPJRuntimeException(String message)
      {
            super(message);
      }

    public FMPJRuntimeException(Throwable cause)
      {
        super(cause);
      }

    public FMPJRuntimeException(String s, Throwable cause)
    {
        super(s, cause);
    }

    /** The exit code of the command that ends because of this exception. */
    public int exitCode()
    {
        return EXIT_FAILURE;
    }
}
