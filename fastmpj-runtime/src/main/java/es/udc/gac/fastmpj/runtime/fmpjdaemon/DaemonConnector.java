package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.EOFException;
import java.io.IOException;
import java.lang.System.Logger.Level;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.SecretStore;

/** Opens connections to daemons with the secret and the timeouts of a command. */
public final class DaemonConnector
{
    private static final System.Logger LOG = FMPJLogging.getLogger(DaemonConnector.class);

    /** What a probe found at an address. */
    public static final class Probe
    {
        /** There is a daemon (RUNNING), there is not (NOT_RUNNING), or there is one that cannot be used by this client (REFUSED). */
        public enum Status
        {
            RUNNING, NOT_RUNNING, REFUSED
        }

        private final Status status;
        private final String detail;

        Probe(Status status, String detail)
        {
            this.status = status;
            this.detail = detail;
        }

        public Status status()
        {
            return status;
        }

        /** Why, in words for the user: empty when a daemon is running without more to say. */
        public String detail()
        {
            return detail;
        }
    }

    private final byte[] secret;
    private final int timeoutMillis;
    private final int heartbeatMillis;

    /**
     * @throws es.udc.gac.fastmpj.runtime.FMPJConfigException the secret cannot be used (permissions, content); it is created if there is none
     */
    public DaemonConnector(FMPJConfig config)
    {
        this(SecretStore.loadOrCreate(config.secretFile()), config.daemonTimeout() * 1000, config.heartbeatInterval() * 1000);
    }

    public DaemonConnector(byte[] secret, int timeoutMillis, int heartbeatMillis)
    {
        this.secret = secret.clone();
        this.timeoutMillis = timeoutMillis;
        this.heartbeatMillis = heartbeatMillis;
    }

    public int heartbeatMillis()
    {
        return heartbeatMillis;
    }

    public int timeoutMillis()
    {
        return timeoutMillis;
    }

    /**
     * Connects and completes the handshake. The first thing that the caller sends goes in the same packet as the proof of the client.
     *
     * @throws UnknownHostException the machine does not exist
     * @throws java.net.ConnectException nobody listens there
     * @throws SocketTimeoutException the connection or the handshake took longer than the timeout
     * @throws RefusedException the daemon refused the client (too many connections, another version, the secret...)
     * @throws ProtocolException what answered is not a daemon, or it does not know the secret
     */
    public DaemonClient connect(String host, int port) throws IOException
    {
        InetSocketAddress address = new InetSocketAddress(host, port);

        if(address.isUnresolved())
            throw new UnknownHostException(host);

        LOG.log(Level.DEBUG, () -> "Connecting to daemon: host=" + host + ", port=" + port);

        return connect(new Socket(), address, host, port);
    }

    /** The connection over a socket that is given, so that a test can give one that is bound already. */
    DaemonClient connect(Socket socket, InetSocketAddress address, String host, int port) throws IOException
    {
        try
        {
            socket.setTcpNoDelay(true);
            socket.connect(address, timeoutMillis);

            if(connectedToItself(socket))
                throw new ConnectException("Connection refused: nothing listens on " + host + ":" + port + " (the connection went to its own socket)");

            socket.setSoTimeout(timeoutMillis);

            FrameReader in = new FrameReader(socket.getInputStream());
            FrameWriter out = new FrameWriter(socket.getOutputStream());
            ClientHandshake handshake = new ClientHandshake(secret);
            handshake.hello(out);
            handshake.complete(in, out);

            LOG.log(Level.DEBUG, () -> "Connected to daemon: host=" + host + ", port=" + port + ", localPort=" + socket.getLocalPort());
            return new DaemonClient(host, socket, in, out);
        }
        catch(IOException | RuntimeException e)
        {
            try
            {
                socket.close();
            }
            catch(IOException closing)
            {
                // the first failure is the one to report
            }

            throw e;
        }
    }

    /**
     * When nothing listens on a port and a client keeps trying, the system can give the client that very port as its local one, and
     * TCP then connects the socket to itself (a simultaneous open). It is not a daemon, and it would look like one that answers.
     */
    static boolean connectedToItself(Socket socket)
    {
        return socket.getLocalPort() == socket.getPort() && socket.getLocalAddress().equals(socket.getInetAddress());
    }

    /**
     * Is there a daemon at that address, as far as a command needs to know. A ping is repeated while a daemon is starting, so a
     * failure to connect is the usual answer and is not logged as a problem.
     *
     * @throws UnknownHostException the machine does not exist
     */
    public Probe probe(String host, int port) throws UnknownHostException
    {
        try(DaemonClient client = connect(host, port))
        {
            client.ping();
            LOG.log(Level.DEBUG, () -> "Daemon answered the ping: host=" + host + ", port=" + port);
            return new Probe(Probe.Status.RUNNING, "");
        }
        catch(UnknownHostException e)
        {
            throw e;
        }
        catch(IOException e)
        {
            return classify(e, host, port);
        }
    }

    /**
     * What a failure to talk to a daemon says about it. For a command that does more than a ping: it tries, and when an
     * {@link IOException} comes out, this is what it is to tell the user.
     */
    public Probe classify(IOException failure, String host, int port)
    {
        if(failure instanceof RefusedException)
        {
            RefusedException e = (RefusedException) failure;
            LOG.log(Level.DEBUG, () -> "Daemon refused the client: host=" + host + ", port=" + port + ", code=" + e.code() + ", reason=" + e.getMessage());

            if(e.code() == ErrorCode.BUSY)
                return new Probe(Probe.Status.RUNNING, "it is busy: " + e.getMessage());

            if(e.code() == ErrorCode.AUTH)
                return new Probe(Probe.Status.REFUSED, "the daemon rejected the secret of this client: check that the secret file is the same on both machines");

            return new Probe(Probe.Status.REFUSED, e.getMessage());
        }

        if(failure instanceof ProtocolException)
        {
            ProtocolException e = (ProtocolException) failure;
            LOG.log(Level.DEBUG, () -> "Nothing that this client can use answered: host=" + host + ", port=" + port + ", code=" + e.code() + ", reason=" + e.getMessage());

            if(e.code() == ErrorCode.AUTH || e.code() == ErrorCode.VERSION)
                return new Probe(Probe.Status.REFUSED, e.getMessage());

            return new Probe(Probe.Status.NOT_RUNNING, e.getMessage());
        }

        if(failure instanceof SocketTimeoutException)
        {
            LOG.log(Level.DEBUG, () -> "No daemon answered in time: host=" + host + ", port=" + port + ", timeout=" + timeoutMillis + " ms");
            return new Probe(Probe.Status.NOT_RUNNING, "no answer in " + timeoutMillis / 1000.0 + " s");
        }

        if(failure instanceof EOFException || failure instanceof SocketException)
        {
            LOG.log(Level.TRACE, () -> "No daemon answered: host=" + host + ", port=" + port + ", reason=" + failure);
            return new Probe(Probe.Status.NOT_RUNNING, failure.getMessage() == null ? failure.toString() : failure.getMessage());
        }

        LOG.log(Level.DEBUG, () -> "The attempt to talk to a daemon failed: host=" + host + ", port=" + port, failure);
        return new Probe(Probe.Status.NOT_RUNNING, failure.toString());
    }
}
