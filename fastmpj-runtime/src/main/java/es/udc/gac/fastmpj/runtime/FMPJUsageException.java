package es.udc.gac.fastmpj.runtime;

/** The command line is wrong (an unknown option, a missing or invalid value): the command ends with {@link #EXIT_USAGE}. */
public class FMPJUsageException extends FMPJRuntimeException
{
    private static final long serialVersionUID = 1L;

    public static final int EXIT_USAGE = 2;

    public FMPJUsageException(String message)
    {
        super(message);
    }

    @Override
    public int exitCode()
    {
        return EXIT_USAGE;
    }
}
