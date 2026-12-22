package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger.Level;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.JobInfo;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ServerHandshake;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJob;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec;
import es.udc.gac.fastmpj.runtime.starter.FMPJStarter;

/**
 * The daemon: it listens, serves each connection in a thread of its own and runs the jobs that its clients ask for. The protocol
 * is described in {@code es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol}.
 *
 * <p>A connection is a handshake and then frames until one end ends it. A connection that starts a job owns it: if the
 * connection is lost the job is cancelled, and only that connection can cancel it with {@code CancelJob}; any authenticated
 * connection can kill a job or all of them with {@code Kill}, which is what {@code fmpjdkilljobs} does. Limits: a number of
 * connections and a smaller one for those still in the handshake, which a handshake that takes longer than the timeout leaves.
 */
public final class DaemonServer
{
    /** What a port is when the command line did not give one: the configured one is used then. */
    public static final int NO_PORT = -99999;

    private static final System.Logger LOG = FMPJLogging.getLogger(DaemonServer.class);
    private static final String SMDEV_MESSAGE = "smdev runs on the machine where the job is launched; use -dev niodev for jobs on daemons";

    /** Starts the processes of the ranks that a daemon has to run, with the installation and the Java of the daemon. */
    @FunctionalInterface
    public interface ProcessFactory
    {
        List<Process> start(StartJob job) throws IOException;

        /**
         * Starts the processes, and says to {@code notices} what the user has to be told about the job. A daemon cannot print it
         * to the user, so it goes with the output of the ranks.
         */
        default List<Process> start(StartJob job, Consumer<String> notices) throws IOException
        {
            return start(job);
        }
    }

    /** The real thing: the processes of the starter that fits the job, built with the configuration of this daemon. */
    public static ProcessFactory starters(FMPJConfig config)
    {
        return new ProcessFactory()
        {
            @Override
            public List<Process> start(StartJob job)
            {
                return start(job, notice -> { });
            }

            @Override
            public List<Process> start(StartJob job, Consumer<String> notices)
            {
                FMPJStarter starter = FMPJStarter.create(job.spec(), job.ranks(), job.hosts(), config);
                List<Process> processes = starter.run();

                starter.notices().forEach(notices);

                return processes;
            }
        };
    }

    private final ServerOptions options;
    private final byte[] secret;
    private final ProcessFactory factory;
    private final AtomicInteger connections = new AtomicInteger();
    private final AtomicInteger handshakes = new AtomicInteger();
    /** Whether a client that knows the secret has been accepted: the daemon that was started for it is no longer waiting for it (see ServerOptions.claimMillis). */
    private final AtomicBoolean claimed = new AtomicBoolean(false);
    private final AtomicInteger connectionNumber = new AtomicInteger();
    private final AtomicLong nextJob = new AtomicLong(1);
    private final Map<Long, RunningJob> jobs = new ConcurrentHashMap<>();
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    /** The refusals of connections over the limits are answered in threads of their own, a few at a time: refusing must not be a way to exhaust the daemon. */
    private final Semaphore refusals = new Semaphore(32);
    private volatile ServerSocket server;
    private volatile boolean running = false;
    private volatile boolean stopped = false;
    private Thread shutdownHook;

    public DaemonServer(ServerOptions options, byte[] secret, ProcessFactory factory)
    {
        this.options = options;
        this.secret = secret.clone();
        this.factory = factory;
    }

    /**
     * Starts listening. It is a step of its own so that the caller can report a port that is not available before it closes its
     * standard streams.
     *
     * @throws FMPJConfigException  the address to listen on is not one of this machine
     * @throws FMPJRuntimeException the port is taken, probably by another daemon
     */
    public void listen()
    {
        InetAddress address = bindAddress();

        try
        {
            server = new ServerSocket(options.port(), 256, address);
        }
        catch(IOException e)
        {
            final String where = hostName();
            LOG.log(Level.ERROR, () -> "Daemon cannot listen, the port may be in use by another daemon: host=" + where + ", port=" + options.port()
                    + ", bind=" + (address == null ? "all" : address.getHostAddress()), e);
            throw new FMPJRuntimeException("FMPJDaemon can not start at machine <" + where + "> and port <" + options.port()
                    + "> (The daemon might already be running...)");
        }

        LOG.log(Level.INFO, () -> "Daemon listening: host=" + hostName() + ", port=" + server.getLocalPort() + ", bind=" + (address == null ? "all" : address.getHostAddress())
                + ", maxConnections=" + options.maxConnections() + ", heartbeat=" + options.heartbeatMillis() + " ms, timeout=" + options.timeoutMillis() + " ms");
    }

    /** The port where it listens, which is the one that the system chose if the options said 0. */
    public int port()
    {
        return server.getLocalPort();
    }

    /** Serves until {@link #stop()}. {@link #listen()} has to be called before. */
    public void serve()
    {
        running = true;
        shutdownHook = new Thread(() ->
        {
            // stop() removes the hook, so it only runs if the JVM ends without a stop order (a signal, for instance)
            LOG.log(Level.INFO, "Daemon is ending without a stop order: killing the jobs that are still running");
            stop();
        }, "fmpjd-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdownHook);

        LOG.log(Level.INFO, () -> "Daemon started: port=" + port());

        if(options.claimMillis() > 0)
            giveUpIfNobodyClaims();

        while(running)
        {
            Socket socket;

            try
            {
                socket = server.accept();
            }
            catch(IOException e)
            {
                if(!running)
                    break;

                LOG.log(Level.ERROR, "Daemon cannot accept a connection", e);

                try
                {
                    Thread.sleep(100);
                }
                catch(InterruptedException ie)
                {
                    Thread.currentThread().interrupt();
                    break;
                }

                continue;
            }

            admit(socket);
        }

        stop();
        LOG.log(Level.INFO, "Daemon stopped");
    }

    /**
     * A daemon that is started by a command on another machine is for that command: if nobody that knows its secret has connected by the deadline, the
     * command cannot reach it and nobody else will stop it, so it stops itself. The thread does not keep the JVM alive.
     */
    private void giveUpIfNobodyClaims()
    {
        final long waitMillis = options.claimMillis();
        Thread claim = new Thread(() ->
        {
            try
            {
                Thread.sleep(waitMillis);
            }
            catch(InterruptedException e)
            {
                return;
            }

            if(running && !claimed.get())
            {
                LOG.log(Level.WARNING, () -> "Daemon stopping: no client that knows its secret has connected in " + waitMillis
                        + " ms, so whoever started it cannot reach it (a firewall, or a name that resolves to another network)");
                stop();
            }
        }, "fmpjd-claim");

        claim.setDaemon(true);
        claim.start();
    }

    /** Stops serving: the jobs are killed, the connections closed and the port freed. It can be called from any thread, also more than once. */
    public void stop()
    {
        synchronized(this)
        {
            if(stopped)
                return;

            stopped = true;
        }

        running = false;
        LOG.log(Level.INFO, () -> "Stopping daemon: jobs to kill=" + jobs.size());

        closeQuietly(server);

        for(RunningJob job : new ArrayList<>(jobs.values()))
            job.cancel(RunningJob.Reason.SHUTDOWN);

        for(Socket socket : sockets)
            closeQuietly(socket);

        if(shutdownHook != null && Thread.currentThread() != shutdownHook)
        {
            try
            {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            }
            catch(IllegalStateException e)
            {
                // The JVM is already shutting down
            }
        }
    }

    private InetAddress bindAddress()
    {
        String bind = options.bind().trim();

        if(bind.isEmpty())
            return null;

        try
        {
            InetAddress address = null;
            NetworkInterface named = NetworkInterface.getByName(bind);

            if(named != null)
                address = firstAddress(named);

            if(address == null)
                address = InetAddress.getByName(bind);

            if(!address.isAnyLocalAddress() && !address.isLoopbackAddress() && NetworkInterface.getByInetAddress(address) == null)
                throw new UnknownHostException("not an address of this machine");

            return address;
        }
        catch(IOException e)
        {
            throw new FMPJConfigException("The address that the daemon is to listen on, fmpjDaemonBind ('" + bind
                    + "'), is not an address or the name of an interface of this machine: " + e.getMessage());
        }
    }

    /** The first address of an interface, the IPv4 ones first. */
    private static InetAddress firstAddress(NetworkInterface network)
    {
        InetAddress first = null;

        for(InetAddress address : Collections.list(network.getInetAddresses()))
        {
            if(address instanceof java.net.Inet4Address)
                return address;

            if(first == null)
                first = address;
        }

        return first;
    }

    private static String hostName()
    {
        try
        {
            return InetAddress.getLocalHost().getHostName();
        }
        catch(UnknownHostException e)
        {
            return "localhost";
        }
    }

    private void admit(Socket socket)
    {
        if(connections.incrementAndGet() > options.maxConnections())
        {
            connections.decrementAndGet();
            LOG.log(Level.WARNING, () -> "Connection refused, too many connections: client=" + socket.getInetAddress().getHostAddress() + ", limit=" + options.maxConnections());
            refuse(socket, "too many connections: this daemon serves at most " + options.maxConnections());
            return;
        }

        if(handshakes.incrementAndGet() > options.maxHandshakes())
        {
            handshakes.decrementAndGet();
            connections.decrementAndGet();
            LOG.log(Level.WARNING, () -> "Connection refused, too many handshakes: client=" + socket.getInetAddress().getHostAddress() + ", limit=" + options.maxHandshakes());
            refuse(socket, "too many connections are in the handshake: this daemon allows " + options.maxHandshakes() + " at the same time");
            return;
        }

        sockets.add(socket);

        try
        {
            Thread thread = new Thread(new Connection(socket), "fmpjd-connection-" + connectionNumber.incrementAndGet());
            thread.setDaemon(true);
            thread.start();
        }
        catch(Throwable t)
        {
            // Out of threads, for instance: the connection is lost, the daemon is not
            LOG.log(Level.ERROR, "A thread for a connection cannot be started", t);
            handshakes.decrementAndGet();
            connections.decrementAndGet();
            sockets.remove(socket);
            closeQuietly(socket);
        }
    }

    /**
     * Tells the client why it is not served and closes. The refusal is written and then what the client has already sent is read, so
     * that closing does not reset the connection and take the refusal with it.
     */
    private void refuse(Socket socket, String message)
    {
        if(!refusals.tryAcquire())
        {
            closeQuietly(socket);
            return;
        }

        Thread thread = new Thread(() ->
        {
            try(socket)
            {
                socket.setSoTimeout(300);
                ServerHandshake.refuse(new FrameWriter(socket.getOutputStream()), ErrorCode.BUSY, message);
                socket.shutdownOutput();
                discard(socket.getInputStream(), 1000);
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "A refusal could not be delivered: " + e);
            }
            finally
            {
                refusals.release();
            }
        }, "fmpjd-refusal");
        thread.setDaemon(true);
        thread.start();
    }

    private static void discard(InputStream in, int maxMillis)
    {
        byte[] sink = new byte[512];
        long end = System.nanoTime() + maxMillis * 1_000_000L;

        try
        {
            while(System.nanoTime() < end && in.read(sink) >= 0)
            {
                // what the client sent before it read the refusal
            }
        }
        catch(IOException e)
        {
            // it timed out or the client went away: either way it is over
        }
    }

    private static void closeQuietly(java.io.Closeable closeable)
    {
        try
        {
            if(closeable != null)
                closeable.close();
        }
        catch(IOException e)
        {
            // nothing to do: it is closed or it cannot be
        }
    }

    private List<JobInfo> listJobs()
    {
        List<JobInfo> list = new ArrayList<>();

        for(RunningJob job : jobs.values())
        {
            if(!job.finished())
                list.add(job.info());
        }

        list.sort((a, b) -> Long.compare(a.id(), b.id()));
        return list;
    }

    /** @return how many jobs were killed; 0 as id means all of them */
    private int kill(long id)
    {
        List<RunningJob> targets = new ArrayList<>();

        if(id == 0)
            targets.addAll(jobs.values());
        else if(jobs.containsKey(id))
            targets.add(jobs.get(id));

        int killed = 0;

        for(RunningJob job : targets)
        {
            if(job.finished())
                continue;

            LOG.log(Level.INFO, () -> "Killing job: job=" + job.id() + ", client=" + job.client());
            job.cancel(RunningJob.Reason.KILLED);
            killed++;
        }

        final int total = killed;
        LOG.log(Level.INFO, () -> "Kill order executed: requested=" + (id == 0 ? "all" : String.valueOf(id)) + ", killed=" + total);
        return killed;
    }

    /** A client, from its handshake to its end. */
    private final class Connection implements Runnable
    {
        private final Socket socket;
        private final String client;
        private FrameReader in;
        private FrameWriter out;
        private boolean handshakeDone = false;
        private boolean stopRequested = false;
        private RunningJob job;

        Connection(Socket socket)
        {
            this.socket = socket;
            this.client = socket.getInetAddress().getHostAddress();
        }

        @Override
        public void run()
        {
            LOG.log(Level.TRACE, () -> "Client connected: client=" + client + ", port=" + socket.getPort());

            try
            {
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(options.timeoutMillis());
                in = new FrameReader(socket.getInputStream());
                out = new FrameWriter(socket.getOutputStream());

                if(handshake())
                    converse();
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "Connection failed: client=" + client + ", reason=" + e);
            }
            finally
            {
                if(!handshakeDone)
                    handshakes.decrementAndGet();

                finish();
                sockets.remove(socket);
                connections.decrementAndGet();

                if(stopRequested)
                    DaemonServer.this.stop();
            }
        }

        private boolean handshake()
        {
            try
            {
                new ServerHandshake(secret, options.productVersion()).perform(in, out);
            }
            catch(ProtocolException e)
            {
                LOG.log(Level.WARNING, () -> "Handshake rejected: client=" + client + ", code=" + e.code() + ", reason=" + e.getMessage());
                return false;
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "The connection ended in the handshake: client=" + client + ", reason=" + e);
                return false;
            }

            handshakes.decrementAndGet();
            handshakeDone = true;
            claimed.set(true);
            LOG.log(Level.DEBUG, () -> "Handshake completed: client=" + client);

            try
            {
                // Twice per interval, so that a heartbeat that is due goes out within an interval and a half: the frames that the
                // other end sends must not keep this one from seeing that it has said nothing for a while
                socket.setSoTimeout(Math.max(1, options.heartbeatMillis() / 2));
            }
            catch(IOException e)
            {
                return false;
            }

            return true;
        }

        private void converse()
        {
            long lastReceived = System.nanoTime();
            String lost = null;
            boolean ownerCancelled = false;

            try
            {
                while(running)
                {
                    FrameType type;

                    // Nothing sent for an interval: say that this end is there, whatever the other end is sending
                    if((System.nanoTime() - out.lastFlushNanos()) / 1_000_000 >= options.heartbeatMillis())
                    {
                        out.heartbeat();
                        out.flush();
                    }

                    try
                    {
                        type = in.next();
                        lastReceived = System.nanoTime();
                    }
                    catch(SocketTimeoutException e)
                    {
                        if(job != null && job.finished())
                            return;

                        long silent = (System.nanoTime() - lastReceived) / 1_000_000;

                        if(silent >= options.silenceLimitMillis())
                        {
                            lost = "no data from the client for " + silent / 1000 + " s";
                            sendError(ErrorCode.TIMEOUT, lost);
                            return;
                        }

                        continue;
                    }
                    catch(ProtocolException e)
                    {
                        LOG.log(Level.WARNING, () -> "Frame refused: client=" + client + ", code=" + e.code() + ", reason=" + e.getMessage());
                        sendError(e.code(), e.getMessage());
                        return;
                    }

                    switch(type)
                    {
                        case HEARTBEAT:
                            break;

                        case PING:
                            out.send(FrameType.PONG);
                            out.flush();
                            break;

                        case LIST_JOBS:
                            out.jobs(listJobs());
                            out.flush();
                            break;

                        case KILL:
                            out.done(kill(in.payload().getLong()));
                            out.flush();
                            break;

                        case STOP:
                            LOG.log(Level.INFO, () -> "Stop order received: client=" + client);
                            out.done(0);
                            out.flush();
                            stopRequested = true;
                            return;

                        case CANCEL_JOB:
                        {
                            long id = in.payload().getLong();

                            if(job == null || job.id() != id)
                            {
                                sendError(ErrorCode.UNSUPPORTED, "job " + id + " does not belong to this connection");
                                return;
                            }

                            LOG.log(Level.INFO, () -> "Job cancelled by its client: job=" + id + ", client=" + client);
                            ownerCancelled = true;
                            job.cancel(RunningJob.Reason.OWNER);
                            break;
                        }

                        case START_JOB:
                            if(!startJob())
                                return;

                            break;

                        default:
                            sendError(ErrorCode.MALFORMED, "a client cannot send a frame of type " + type);
                            return;
                    }
                }
            }
            catch(IOException e)
            {
                lost = "the connection ended: " + (e instanceof EOFException ? "closed by the client" : e.toString());
            }
            finally
            {
                if(job != null && !job.finished() && running && !ownerCancelled)
                {
                    final String reason = lost == null ? "the connection was closed" : lost;
                    LOG.log(Level.WARNING, () -> "Client lost, job cancelled: job=" + job.id() + ", client=" + client + ", reason=" + reason);
                    job.cancel(RunningJob.Reason.LOST);
                }
            }
        }

        /** @return false if the connection has to end */
        private boolean startJob() throws IOException
        {
            if(job != null)
            {
                sendError(ErrorCode.UNSUPPORTED, "this connection already runs a job");
                return false;
            }

            StartJob request;

            try
            {
                request = StartJobCodec.decode(in.payload());
            }
            catch(ProtocolException e)
            {
                LOG.log(Level.WARNING, () -> "Job refused: client=" + client + ", code=" + e.code() + ", reason=" + e.getMessage());
                sendError(e.code(), e.getMessage());
                return false;
            }

            if(request.spec().device().equalsIgnoreCase("smdev"))
            {
                LOG.log(Level.WARNING, () -> "Job refused, smdev does not run on daemons: client=" + client);
                sendError(ErrorCode.UNSUPPORTED, SMDEV_MESSAGE);
                return false;
            }

            String invalid = validate(request);

            if(invalid != null)
            {
                LOG.log(Level.WARNING, () -> "Job refused: client=" + client + ", reason=" + invalid);
                sendError(ErrorCode.MALFORMED, invalid);
                return false;
            }

            long id = nextJob.getAndIncrement();
            RunningJob started = new RunningJob(id, request, client, out, factory, () ->
            {
                jobs.remove(id);

                try
                {
                    // The end of the job is the end of what this connection sends; the client closes its side when it has read it
                    socket.shutdownOutput();
                }
                catch(IOException e)
                {
                    // the client went away
                }
            });

            jobs.put(id, started);
            job = started;

            out.jobAccepted(id);
            out.flush();

            final int count = request.ranks().length;
            LOG.log(Level.INFO, () -> "Job accepted: job=" + id + ", client=" + client + ", ranks=" + java.util.Arrays.toString(request.ranks()) + ", processes=" + count
                    + ", device=" + request.spec().device());

            started.start();
            return true;
        }

        private String validate(StartJob request)
        {
            int nprocs = request.spec().nprocs();
            int[] ranks = request.ranks();

            if(nprocs < 1)
                return "a job needs at least one process, not " + nprocs;

            if(request.hosts().size() != nprocs)
                return "the job has " + nprocs + " processes and " + request.hosts().size() + " hosts";

            if(ranks.length == 0)
                return "the job gives this daemon no ranks to run";

            boolean[] seen = new boolean[nprocs];

            for(int rank : ranks)
            {
                if(rank < 0 || rank >= nprocs)
                    return "rank " + rank + " is not one of the " + nprocs + " ranks of the job";

                if(seen[rank])
                    return "rank " + rank + " is given twice";

                seen[rank] = true;
            }

            return null;
        }

        private void sendError(ErrorCode code, String message)
        {
            try
            {
                out.error(code, message);
                out.flush();
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "The error cannot be told to the client: client=" + client + ", reason=" + e);
            }
        }

        /** Closes after what the client has already sent has been read: a close with unread data resets the connection and can take the last frame with it. */
        private void finish()
        {
            try
            {
                if(!socket.isClosed())
                {
                    socket.shutdownOutput();
                    socket.setSoTimeout(200);
                    discard(socket.getInputStream(), 200);
                }
            }
            catch(IOException e)
            {
                // the connection is already gone
            }

            closeQuietly(socket);
        }
    }
}
