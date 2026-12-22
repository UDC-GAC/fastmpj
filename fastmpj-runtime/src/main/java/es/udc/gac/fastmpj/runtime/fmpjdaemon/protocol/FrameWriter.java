package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Writes the handshake and the frames of one connection. Nothing reaches the network until {@link #flush()}, so the
 * caller decides how many frames go in a packet: that is what keeps a line of output from costing a packet. The buffer
 * is a little larger than the biggest block of output, so that such a block is not split. Every method is
 * synchronized: the threads that relay the output of the ranks, the heartbeat and the one that answers share a writer.
 */
public final class FrameWriter
{
    private static final int BUFFER_SIZE = 64 * 1024 + 64;

    private final DataOutputStream out;
    private boolean pending = false;
    private long lastFlushNanos = System.nanoTime();

    public FrameWriter(OutputStream out)
    {
        this.out = new DataOutputStream(new BufferedOutputStream(out, BUFFER_SIZE));
    }

    /** Sends what has been written. A flush with nothing to send sends nothing, and does not count as having sent. */
    public synchronized void flush() throws IOException
    {
        if(!pending)
            return;

        out.flush();
        pending = false;
        lastFlushNanos = System.nanoTime();
    }

    /**
     * The {@code System.nanoTime()} of the last flush that sent something, or the creation of the writer: how long ago the other
     * end heard from this one, which is what decides whether a heartbeat is due.
     */
    public synchronized long lastFlushNanos()
    {
        return lastFlushNanos;
    }

    /** Raw bytes of the handshake, which has no frames. */
    synchronized void writeRaw(byte[] bytes) throws IOException
    {
        pending = true;
        out.write(bytes);
    }

    synchronized void writeByte(int value) throws IOException
    {
        pending = true;
        out.writeByte(value);
    }

    synchronized void writeShort(int value) throws IOException
    {
        pending = true;
        out.writeShort(value);
    }

    synchronized void writeString16(String text) throws IOException
    {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);

        if(bytes.length > 0xFFFF)
            throw new IllegalArgumentException("the text is " + bytes.length + " bytes long, the limit is 65535");

        pending = true;
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    /** A frame without payload. */
    public synchronized void send(FrameType type) throws IOException
    {
        header(type, 0);
    }

    /** A frame with a payload that the caller has encoded (the one of {@code StartJob}, for instance). */
    public synchronized void send(FrameType type, byte[] payload) throws IOException
    {
        if(payload.length > Protocol.MAX_PAYLOAD)
            throw new IllegalArgumentException("a payload of " + payload.length + " bytes is above the limit of " + Protocol.MAX_PAYLOAD);

        header(type, payload.length);
        out.write(payload);
    }

    public synchronized void heartbeat() throws IOException
    {
        header(FrameType.HEARTBEAT, 0);
    }

    public synchronized void jobAccepted(long jobId) throws IOException
    {
        header(FrameType.JOB_ACCEPTED, 8);
        out.writeLong(jobId);
    }

    /** The bytes go from the array to the buffer of the stream: nothing is copied before. */
    public synchronized void rankOutput(int rank, byte[] data, int offset, int length) throws IOException
    {
        if(length > Protocol.MAX_PAYLOAD - 4)
            throw new IllegalArgumentException("a block of " + length + " bytes does not fit in a frame");

        header(FrameType.RANK_OUTPUT, 4 + length);
        out.writeInt(rank);
        out.write(data, offset, length);
    }

    public synchronized void rankExited(int rank, int exitCode, long elapsedMillis) throws IOException
    {
        header(FrameType.RANK_EXITED, 16);
        out.writeInt(rank);
        out.writeInt(exitCode);
        out.writeLong(elapsedMillis);
    }

    public synchronized void error(ErrorCode code, String message) throws IOException
    {
        byte[] text = message.getBytes(StandardCharsets.UTF_8);
        int length = Math.min(text.length, 0xFFFF);

        header(FrameType.ERROR, 3 + length);
        out.writeByte(code.code());
        out.writeShort(length);
        out.write(text, 0, length);
    }

    public synchronized void done(int count) throws IOException
    {
        header(FrameType.DONE, 4);
        out.writeInt(count);
    }

    /** Orders the daemon to kill a job, or all of them with 0. */
    public synchronized void kill(long jobId) throws IOException
    {
        header(FrameType.KILL, 8);
        out.writeLong(jobId);
    }

    public synchronized void cancelJob(long jobId) throws IOException
    {
        header(FrameType.CANCEL_JOB, 8);
        out.writeLong(jobId);
    }

    public synchronized void jobs(List<JobInfo> jobs) throws IOException
    {
        int length = 4;
        byte[][] clients = new byte[jobs.size()][];

        for(int i = 0; i < clients.length; i++)
        {
            clients[i] = jobs.get(i).client().getBytes(StandardCharsets.UTF_8);
            length += JobInfo.FIXED_SIZE + clients[i].length;
        }

        if(length > Protocol.MAX_PAYLOAD)
            throw new IllegalArgumentException("the list of " + jobs.size() + " jobs does not fit in a frame");

        header(FrameType.JOBS, length);
        out.writeInt(clients.length);

        for(int i = 0; i < clients.length; i++)
        {
            JobInfo job = jobs.get(i);
            out.writeLong(job.id());
            out.writeInt(job.firstRank());
            out.writeInt(job.lastRank());
            out.writeLong(job.startedMillis());
            out.writeShort(clients[i].length);
            out.write(clients[i]);
        }
    }

    private void header(FrameType type, int length) throws IOException
    {
        pending = true;
        out.writeByte(type.code());
        out.writeInt(length);
    }
}
