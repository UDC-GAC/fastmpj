package es.udc.gac.fastmpj.it.harness;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Something that listens where a daemon should and is not one, to see what the commands do with it: a program that
 * hangs, one that is not a daemon, a daemon that cannot prove who it is, or the client itself when TCP connects a
 * socket to itself. Everything that the commands send is recorded.
 */
public final class FakeServer implements AutoCloseable
{
    public enum Behavior
    {
        /** Accepts and reads, never answers. */
        MUTE,
        /** Sends back every byte it receives: what a client reads when TCP connects its socket to itself. */
        ECHO,
        /** Closes every connection at once. */
        CLOSE,
        /** Answers with bytes that are not the protocol. */
        NOT_A_DAEMON,
        /** Answers the first message as a daemon would, with a proof that does not match the secret. */
        WRONG_PROOF,
        /** Refuses the first message with an error that says that the versions differ. */
        VERSION_ERROR
    }

    private final Behavior behavior;
    private final ServerSocket server;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final ByteArrayOutputStream received = new ByteArrayOutputStream();
    private volatile int connections = 0;

    private FakeServer(Behavior behavior, int port) throws IOException
    {
        this.behavior = behavior;
        this.server = new ServerSocket(port);
    }

    /** Starts listening on a free port. */
    public static FakeServer start(Behavior behavior)
    {
        try
        {
            FakeServer fake = new FakeServer(behavior, Ports.free());
            Thread acceptor = new Thread(fake::acceptLoop, "fake-server-" + behavior);
            acceptor.setDaemon(true);
            acceptor.start();
            return fake;
        }
        catch(IOException e)
        {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public int port()
    {
        return server.getLocalPort();
    }

    /** Everything that clients have sent so far. */
    public byte[] received()
    {
        synchronized(received)
        {
            return received.toByteArray();
        }
    }

    public int connections()
    {
        return connections;
    }

    private void acceptLoop()
    {
        while(!server.isClosed())
        {
            try
            {
                Socket socket = server.accept();
                connections++;
                sockets.add(socket);

                Thread handler = new Thread(() -> serve(socket), "fake-server-connection");
                handler.setDaemon(true);
                handler.start();
            }
            catch(IOException e)
            {
                return;
            }
        }
    }

    private void serve(Socket socket)
    {
        try(socket)
        {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            switch(behavior)
            {
                case CLOSE:
                    return;

                case NOT_A_DAEMON:
                    out.write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    drain(in);
                    return;

                case ECHO:
                {
                    byte[] buffer = new byte[4096];
                    int n;

                    while((n = in.read(buffer)) >= 0)
                    {
                        record(buffer, n);
                        out.write(buffer, 0, n);
                        out.flush();
                    }

                    return;
                }

                case WRONG_PROOF:
                {
                    // The first message of the client: magic, version and nonce
                    byte[] hello = in.readNBytes(4 + 2 + WireClient.NONCE_LENGTH);
                    record(hello, hello.length);

                    DataOutputStream data = new DataOutputStream(out);
                    data.write(WireClient.DAEMON_MAGIC);
                    data.writeShort(WireClient.PROTOCOL_VERSION);
                    data.writeByte(0);
                    byte[] random = new byte[WireClient.NONCE_LENGTH + WireClient.PROOF_LENGTH];
                    new SecureRandom().nextBytes(random);
                    data.write(random);
                    data.flush();
                    drain(in);
                    return;
                }

                case VERSION_ERROR:
                {
                    byte[] hello = in.readNBytes(4 + 2 + WireClient.NONCE_LENGTH);
                    record(hello, hello.length);

                    byte[] text = "protocol version mismatch: this daemon speaks version 99 (FastMPJ 9.9.9), the client speaks version 1"
                            .getBytes(StandardCharsets.UTF_8);
                    DataOutputStream data = new DataOutputStream(out);
                    data.write(WireClient.DAEMON_MAGIC);
                    data.writeShort(99);
                    data.writeByte(1);
                    data.writeByte(WireClient.VERSION);
                    data.writeShort(text.length);
                    data.write(text);
                    data.flush();
                    drain(in);
                    return;
                }

                case MUTE:
                default:
                    drain(in);
                    return;
            }
        }
        catch(IOException e)
        {
            // the client went away or the test closed the server
        }
    }

    private void drain(InputStream in) throws IOException
    {
        byte[] buffer = new byte[4096];
        int n;

        while((n = in.read(buffer)) >= 0)
            record(buffer, n);
    }

    private void record(byte[] bytes, int count)
    {
        synchronized(received)
        {
            received.write(bytes, 0, count);
        }
    }

    @Override
    public void close()
    {
        try
        {
            server.close();
        }
        catch(IOException e)
        {
            // closing
        }

        for(Socket socket : sockets)
        {
            try
            {
                socket.close();
            }
            catch(IOException e)
            {
                // closing
            }
        }
    }
}
