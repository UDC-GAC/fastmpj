package es.udc.gac.fastmpj.runtime;

/** The installation or its configuration cannot be used: the command ends with {@link #EXIT_CONFIG}. */
public class FMPJConfigException extends FMPJRuntimeException
{
    private static final long serialVersionUID = 1L;

    public static final int EXIT_CONFIG = 3;

    public FMPJConfigException(String message)
    {
        super(message);
    }

    public FMPJConfigException(String message, Throwable cause)
    {
        super(message, cause);
    }

    @Override
    public int exitCode()
    {
        return EXIT_CONFIG;
    }
}
