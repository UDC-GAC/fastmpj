package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.runtime.JobSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec;

/** A client of the daemon made of the pieces of the protocol, so that the tests of the server do not depend on the client that the runtime has. */
final class TestClient implements AutoCloseable
{
    /** What a frame of the daemon said, in the form that the tests compare. */
    static final class Event
    {
        final FrameType type;
        final String text;

        Event(FrameType type, String text)
        {
            this.type = type;
            this.text = text;
        }

        @Override
        public String toString()
        {
            return type + (text.isEmpty() ? "" : " " + text);
        }
    }

    final Socket socket;
    final FrameReader in;
    final FrameWriter out;

    private TestClient(Socket socket) throws IOException
    {
        this.socket = socket;
        this.in = new FrameReader(socket.getInputStream());
        this.out = new FrameWriter(socket.getOutputStream());
    }

    /** Connects without any handshake. */
    static TestClient raw(int port, int readTimeoutMillis) throws IOException
    {
        Socket socket = new Socket();
        socket.setTcpNoDelay(true);
        socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
        socket.setSoTimeout(readTimeoutMillis);
        return new TestClient(socket);
    }

    /** Connects and completes the handshake. */
    static TestClient connect(int port, byte[] secret) throws IOException
    {
        TestClient client = raw(port, 10_000);
        ClientHandshake handshake = new ClientHandshake(secret);
        handshake.hello(client.out);
        handshake.complete(client.in, client.out);
        return client;
    }

    void send(FrameType type) throws IOException
    {
        out.send(type);
        out.flush();
    }

    void startJob(JobSpec spec, int[] ranks, List<String> hosts) throws IOException
    {
        out.send(FrameType.START_JOB, StartJobCodec.encode(spec, ranks, hosts));
        out.flush();
    }

    /** Reads frames until one of the given type, or until the connection ends; heartbeats are not events. */
    List<Event> readUntil(FrameType last) throws IOException
    {
        List<Event> events = new ArrayList<>();

        while(true)
        {
            FrameType type;

            try
            {
                type = in.next();
            }
            catch(java.io.EOFException e)
            {
                return events;
            }

            if(type == FrameType.HEARTBEAT)
                continue;

            events.add(describe(type));

            if(type == last)
                return events;
        }
    }

    /** The next frame that is not a heartbeat. */
    Event next() throws IOException
    {
        FrameType type;

        do
        {
            type = in.next();
        }
        while(type == FrameType.HEARTBEAT);

        return describe(type);
    }

    /** True if the connection is closed by the daemon within the time, whatever it still sends. */
    boolean closedWithin(int millis)
    {
        try
        {
            socket.setSoTimeout(millis);

            while(true)
                in.next();
        }
        catch(java.net.SocketTimeoutException e)
        {
            return false;
        }
        catch(IOException e)
        {
            return true;
        }
    }

    private Event describe(FrameType type) throws IOException
    {
        switch(type)
        {
            case RANK_OUTPUT:
            {
                int rank = in.payload().getInt();
                byte[] text = new byte[in.length() - 4];
                in.payload().get(text);
                return new Event(type, rank + ":" + new String(text, StandardCharsets.UTF_8));
            }
            case RANK_EXITED:
                return new Event(type, in.payload().getInt() + ":" + in.payload().getInt());
            case JOB_ACCEPTED:
                return new Event(type, String.valueOf(in.payload().getLong()));
            case DONE:
                return new Event(type, String.valueOf(in.payload().getInt()));
            case ERROR:
                return new Event(type, in.refusal().code() + ": " + in.refusal().getMessage());
            case JOBS:
                return new Event(type, in.jobs().toString());
            default:
                return new Event(type, "");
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
            throw new UncheckedIOException(e);
        }
    }
}
