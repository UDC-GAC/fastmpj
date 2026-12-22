package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

/**
 * The frames of the protocol with the size that their payload can have: a frame that does not fit its type is malformed,
 * and a reader finds it out from the header, before it reads the payload.
 */
public enum FrameType
{
    START_JOB(0x01, 0, Protocol.MAX_PAYLOAD),
    CANCEL_JOB(0x02, 8, 8),
    KILL(0x03, 8, 8),
    PING(0x04, 0, 0),
    STOP(0x05, 0, 0),
    LIST_JOBS(0x06, 0, 0),
    /** Sent by both ends, when they have said nothing for an interval. */
    HEARTBEAT(0x07, 0, 0),

    JOB_ACCEPTED(0x81, 8, 8),
    RANK_OUTPUT(0x82, 4, Protocol.MAX_PAYLOAD),
    RANK_EXITED(0x83, 16, 16),
    JOB_FINISHED(0x84, 0, 0),
    ERROR(0x85, 3, Protocol.MAX_PAYLOAD),
    PONG(0x86, 0, 0),
    JOBS(0x87, 4, Protocol.MAX_PAYLOAD),
    DONE(0x88, 4, 4);

    private static final FrameType[] BY_CODE = new FrameType[256];

    static
    {
        for(FrameType type : values())
            BY_CODE[type.code] = type;
    }

    private final int code;
    private final int minPayload;
    private final int maxPayload;

    FrameType(int code, int minPayload, int maxPayload)
    {
        this.code = code;
        this.minPayload = minPayload;
        this.maxPayload = maxPayload;
    }

    public int code()
    {
        return code;
    }

    public int minPayload()
    {
        return minPayload;
    }

    public int maxPayload()
    {
        return maxPayload;
    }

    public boolean fromClient()
    {
        return code < 0x80;
    }

    public boolean fromDaemon()
    {
        return code >= 0x80 || this == HEARTBEAT;
    }

    /** The type with that code, or null if there is none. */
    public static FrameType of(int code)
    {
        return code >= 0 && code < BY_CODE.length ? BY_CODE[code] : null;
    }
}
