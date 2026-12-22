package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.IOException;

/** The other end said, with an error frame, that it does not go on; the message is the one that it wrote. */
public class RefusedException extends IOException
{
    private static final long serialVersionUID = 1L;

    private final int rawCode;

    public RefusedException(int rawCode, String message)
    {
        super(message);
        this.rawCode = rawCode;
    }

    /** The reason, or null if the code is not in the table of this release. */
    public ErrorCode code()
    {
        return ErrorCode.of(rawCode);
    }

    public int rawCode()
    {
        return rawCode;
    }
}
