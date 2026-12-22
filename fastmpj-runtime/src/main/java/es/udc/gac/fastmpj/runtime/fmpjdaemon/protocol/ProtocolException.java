package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.IOException;

/** The other end did not follow the protocol: {@link #code()} is what to answer, if there is still somebody to answer. */
public class ProtocolException extends IOException
{
    private static final long serialVersionUID = 1L;

    private final ErrorCode code;

    public ProtocolException(ErrorCode code, String message)
    {
        super(message);
        this.code = code;
    }

    public ErrorCode code()
    {
        return code;
    }
}
