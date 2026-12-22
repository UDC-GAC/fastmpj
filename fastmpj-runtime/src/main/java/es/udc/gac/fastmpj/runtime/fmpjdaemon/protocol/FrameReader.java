package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the handshake and the frames of one connection. A frame is checked from its header: nothing is read or
 * allocated for a type that does not exist, a payload above the limit, or a size that its type cannot have. The
 * payload is read into one buffer that is reused for every frame, so reading does not allocate per frame: what
 * {@link #payload()} returns is valid until the next call to {@link #next()}. Not thread safe: one thread reads.
 */
public final class FrameReader
{
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int INITIAL_PAYLOAD = 4096;

    private final DataInputStream in;
    private byte[] data = new byte[INITIAL_PAYLOAD];
    private ByteBuffer view = ByteBuffer.wrap(data);
    private int length;

    public FrameReader(InputStream in)
    {
        this.in = new DataInputStream(new BufferedInputStream(in, BUFFER_SIZE));
        this.view.limit(0);
    }

    /**
     * Waits for the next frame and reads its payload.
     *
     * @throws java.io.EOFException the connection ended
     * @throws ProtocolException    the header is not one that a correct end sends: its code says which answer
     */
    public FrameType next() throws IOException
    {
        int code = in.readUnsignedByte();
        int size = in.readInt();
        FrameType type = FrameType.of(code);

        if(type == null)
            throw new ProtocolException(ErrorCode.MALFORMED, String.format("unknown type of frame 0x%02x", code));

        if(size < 0 || size > Protocol.MAX_PAYLOAD)
            throw new ProtocolException(ErrorCode.TOO_LARGE, "a frame of type " + type + " claims " + (size & 0xFFFFFFFFL)
                    + " bytes of payload, the limit is " + Protocol.MAX_PAYLOAD);

        if(size < type.minPayload() || size > type.maxPayload())
            throw new ProtocolException(ErrorCode.MALFORMED, "a frame of type " + type + " has " + size + " bytes of payload, which is not valid for it");

        if(size > data.length)
        {
            data = new byte[Math.min(Protocol.MAX_PAYLOAD, Math.max(size, data.length * 2))];
            view = ByteBuffer.wrap(data);
        }

        in.readFully(data, 0, size);
        length = size;
        view.clear().limit(size);

        return type;
    }

    /** The size of the payload of the last frame. */
    public int length()
    {
        return length;
    }

    /** The payload of the last frame, positioned where the caller left it; the same object for every frame. */
    public ByteBuffer payload()
    {
        return view;
    }

    /** The payload of the last frame, an error frame, as the refusal that it is. */
    public RefusedException refusal() throws ProtocolException
    {
        ByteBuffer body = view.duplicate();
        body.position(0).limit(length);

        int code = body.get() & 0xFF;
        int size = body.getShort() & 0xFFFF;

        if(size != body.remaining())
            throw new ProtocolException(ErrorCode.MALFORMED, "an error frame says that its message has " + size + " bytes but it has " + body.remaining());

        return new RefusedException(code, new String(data, body.position(), size, StandardCharsets.UTF_8));
    }

    /** The payload of the last frame, a list of jobs. */
    public List<JobInfo> jobs() throws ProtocolException
    {
        ByteBuffer body = view.duplicate();
        body.position(0).limit(length);

        int count = body.getInt();

        // Each job takes at least its fixed part: a count that cannot fit is not allocated
        if(count < 0 || (long) count * JobInfo.FIXED_SIZE > body.remaining())
            throw new ProtocolException(ErrorCode.MALFORMED, "a list of jobs says that it has " + (count & 0xFFFFFFFFL) + " jobs, which do not fit in " + length + " bytes");

        List<JobInfo> jobs = new ArrayList<>(count);

        for(int i = 0; i < count; i++)
        {
            if(body.remaining() < JobInfo.FIXED_SIZE)
                throw new ProtocolException(ErrorCode.MALFORMED, "a list of jobs ends in the middle of a job");

            long id = body.getLong();
            int first = body.getInt();
            int last = body.getInt();
            long started = body.getLong();
            int size = body.getShort() & 0xFFFF;

            if(size > body.remaining())
                throw new ProtocolException(ErrorCode.MALFORMED, "a list of jobs ends in the middle of a job");

            jobs.add(new JobInfo(id, first, last, started, new String(data, body.position(), size, StandardCharsets.UTF_8)));
            body.position(body.position() + size);
        }

        if(body.hasRemaining())
            throw new ProtocolException(ErrorCode.MALFORMED, "a list of jobs has " + body.remaining() + " bytes after the last job");

        return jobs;
    }

    // ---- The handshake, which comes before the frames and is read from the same buffered stream

    byte[] readBytes(int count) throws IOException
    {
        byte[] bytes = new byte[count];
        in.readFully(bytes);
        return bytes;
    }

    int readUnsignedByte() throws IOException
    {
        return in.readUnsignedByte();
    }

    int readUnsignedShort() throws IOException
    {
        return in.readUnsignedShort();
    }

    String readString16() throws IOException
    {
        return new String(readBytes(in.readUnsignedShort()), StandardCharsets.UTF_8);
    }
}
