package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.net.Socket;
import java.util.List;

import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.JobInfo;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException;

/**
 * A connection to a daemon whose handshake is complete, with the orders that a command can give it. Get one from
 * {@link DaemonConnector#connect}. A connection serves orders until it is closed, and one that starts a job
 * ({@link es.udc.gac.fastmpj.runtime.JobRunner}) is that job's for as long as it lasts.
 */
public final class DaemonClient implements AutoCloseable
{
    private final String host;
    private final Socket socket;
    private final FrameReader in;
    private final FrameWriter out;

    DaemonClient(String host, Socket socket, FrameReader in, FrameWriter out)
    {
        this.host = host;
        this.socket = socket;
        this.in = in;
        this.out = out;
    }

    public String host()
    {
        return host;
    }

    public FrameReader in()
    {
        return in;
    }

    public FrameWriter out()
    {
        return out;
    }

    public Socket socket()
    {
        return socket;
    }

    /** Is anybody there: the daemon answers with a pong. */
    public void ping() throws IOException
    {
        out.send(FrameType.PING);
        out.flush();
        expect(FrameType.PONG);
    }

    public List<JobInfo> listJobs() throws IOException
    {
        out.send(FrameType.LIST_JOBS);
        out.flush();
        expect(FrameType.JOBS);
        return in.jobs();
    }

    /** Kills a job of any client, or all of them with 0; returns how many were killed. */
    public int kill(long jobId) throws IOException
    {
        out.kill(jobId);
        out.flush();
        expect(FrameType.DONE);
        return in.payload().getInt();
    }

    /** Orders the daemon to stop; it answers before it does. */
    public void stop() throws IOException
    {
        out.send(FrameType.STOP);
        out.flush();
        expect(FrameType.DONE);
    }

    /**
     * Reads until the frame that answers an order. The heartbeats of the daemon are not an answer.
     *
     * @throws es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException the daemon answered with an error
     */
    private void expect(FrameType expected) throws IOException
    {
        while(true)
        {
            FrameType type = in.next();

            if(type == expected)
                return;

            if(type == FrameType.ERROR)
                throw in.refusal();

            if(type != FrameType.HEARTBEAT)
                throw new ProtocolException(ErrorCode.MALFORMED, "the daemon answered with a frame of type " + type + " where " + expected + " was expected");
        }
    }

    @Override
    public void close()
    {
        try
        {
            socket.close();
        }
        catch(IOException e)
        {
            // the connection is over either way
        }
    }
}
