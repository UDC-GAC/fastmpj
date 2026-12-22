package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.ProcessSupervisor;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;

/**
 * Where the output of the ranks of a job goes in a daemon: into frames for the client, with many lines in each. The lines of a
 * rank are gathered into a block of up to 64 KiB that is sent when it is full, and everything that is waiting is sent when the
 * ranks pause ({@link #idle}), so a line of output costs neither a frame nor a packet and does not wait for more than a pause.
 * The end of a rank is sent at once, after the output that the rank had gathered.
 */
final class FrameOutput implements ProcessSupervisor.Output
{
    /** The most output in a frame, which leaves room for the rank in the 1 MiB that a frame can carry. */
    static final int BLOCK = 64 * 1024 - 4;

    private final FrameWriter out;
    private final long beginNanos;
    private final boolean tag;
    private final Map<Integer, Batch> batches = new HashMap<>();

    /** The output of one rank that has not been sent yet. */
    private static final class Batch
    {
        byte[] data = new byte[8192];
        int length = 0;

        void append(byte[] bytes)
        {
            if(length + bytes.length + 1 > data.length)
                data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, length + bytes.length + 1));

            System.arraycopy(bytes, 0, data, length, bytes.length);
            length += bytes.length;
            data[length++] = '\n';
        }
    }

    /**
     * @param beginNanos the {@code System.nanoTime()} at which the job started, from which the time of the end of a rank is counted
     * @param tag        put the rank before every line
     */
    FrameOutput(FrameWriter out, long beginNanos, boolean tag)
    {
        this.out = out;
        this.beginNanos = beginNanos;
        this.tag = tag;
    }

    @Override
    public void line(String line, int rank) throws IOException
    {
        Batch batch = batches.computeIfAbsent(rank, r -> new Batch());
        byte[] bytes = (tag ? "[" + rank + "]" + line : line).getBytes(StandardCharsets.UTF_8);

        if(batch.length > 0 && batch.length + bytes.length + 1 > BLOCK)
            send(rank, batch);

        batch.append(bytes);
    }

    @Override
    public void exited(ProcessSupervisor.Exit exit) throws IOException
    {
        // What the rank printed first: nothing that it said may come after the news of its end
        Batch batch = batches.get(exit.firstRank());

        if(batch != null && batch.length > 0)
            send(exit.firstRank(), batch);

        out.rankExited(exit.firstRank(), exit.code(), elapsedMillis(exit));
        out.flush();
    }

    @Override
    public void idle() throws IOException
    {
        for(Map.Entry<Integer, Batch> entry : batches.entrySet())
        {
            if(entry.getValue().length > 0)
                send(entry.getKey(), entry.getValue());
        }

        out.flush();
    }

    long elapsedMillis(ProcessSupervisor.Exit exit)
    {
        return Math.max(0, (exit.endedNanos() - beginNanos) / 1_000_000);
    }

    private void send(int rank, Batch batch) throws IOException
    {
        out.rankOutput(rank, batch.data, 0, batch.length);
        batch.length = 0;
    }
}
