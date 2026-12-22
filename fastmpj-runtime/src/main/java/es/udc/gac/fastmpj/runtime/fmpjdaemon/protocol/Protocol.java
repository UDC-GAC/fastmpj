package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.nio.charset.StandardCharsets;

/** The constants of the protocol between the clients and the daemons, see the documentation of the package. */
public final class Protocol
{
    /** Changes when the frames or the handshake change; client and daemon have to agree on it exactly. */
    public static final int VERSION = 1;

    /** The most that a frame can carry. A reader checks it before it reads or allocates anything. */
    public static final int MAX_PAYLOAD = 1 << 20;

    public static final int NONCE_LENGTH = 16;
    public static final int PROOF_LENGTH = 32;
    public static final int SECRET_LENGTH = 32;

    public static final byte[] CLIENT_MAGIC = "FMPC".getBytes(StandardCharsets.US_ASCII);
    public static final byte[] DAEMON_MAGIC = "FMPD".getBytes(StandardCharsets.US_ASCII);

    private Protocol()
    {}
}
