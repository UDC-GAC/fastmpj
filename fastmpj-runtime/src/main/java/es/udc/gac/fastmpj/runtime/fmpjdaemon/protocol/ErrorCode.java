package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

/** Why a daemon refuses to go on, as it is sent in an error frame. */
public enum ErrorCode
{
    AUTH(1),
    VERSION(2),
    BUSY(3),
    MALFORMED(4),
    TOO_LARGE(5),
    UNSUPPORTED(6),
    TIMEOUT(7);

    private static final ErrorCode[] BY_CODE = new ErrorCode[256];

    static
    {
        for(ErrorCode code : values())
            BY_CODE[code.code] = code;
    }

    private final int code;

    ErrorCode(int code)
    {
        this.code = code;
    }

    public int code()
    {
        return code;
    }

    /** The error with that code, or null if it is not in the table (a later release can have more). */
    public static ErrorCode of(int code)
    {
        return code >= 0 && code < BY_CODE.length ? BY_CODE[code] : null;
    }
}
