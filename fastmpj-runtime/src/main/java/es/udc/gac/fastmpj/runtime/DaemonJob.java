package es.udc.gac.fastmpj.runtime;

import java.io.EOFException;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.System.Logger.Level;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Exit;
import es.udc.gac.fastmpj.runtime.allocation.Allocation;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonClient;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameReader;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec;

/**
 * A job that runs on daemons, as the command that launched it sees it: it starts the job on the daemon of every node, prints the
 * output of the ranks as it arrives, and decides how the job ends. A thread reads each connection, so that a daemon that stops
 * answering is noticed without stopping the others, and hands what it reads to the thread that prints, which is also the one that
 * decides, so the order in which the daemons' news arrive is the order in which they are acted on (the first rank to fail is
 * the first whose end arrives).
 *
 * <p>The job ends with the code of the first rank that fails, or 1 if the job cannot go on for another reason (a daemon that
 * cannot be reached, refuses it or is lost). Whichever way it ends, the job is cancelled in every daemon that still runs it and
 * the end is waited for, so the ranks are dead when the command returns.
 */
final class DaemonJob
{
    private static final System.Logger LOG = FMPJLogging.getLogger(DaemonJob.class);
    /** The most that the end of the job is waited for after it has been cancelled. */
    private static final int CANCEL_WAIT_MILLIS = 10_000;

    private enum Kind
    {
        OUTPUT, EXITED, ACCEPTED, FINISHED, REFUSED, LOST
    }

    /** What a reader tells the thread that decides. */
    private static final class Event
    {
        final Kind kind;
        final Session session;
        final String text;
        final int rank;
        final int code;
        final long millis;
        final long id;

        Event(Kind kind, Session session, String text, int rank, int code, long millis, long id)
        {
            this.kind = kind;
            this.session = session;
            this.text = text;
            this.rank = rank;
            this.code = code;
            this.millis = millis;
            this.id = id;
        }
    }

    /** The connection with the daemon of one node. */
    private final class Session
    {
        final String host;
        final DaemonClient client;
        volatile long jobId = -1;
        /**
         * The daemon has said the last it will say: the job finished there, it refused it, or the connection is lost. It is set after the
         * last news has been handed over, because the thread that decides ends when every session is done and nothing is left to read.
         */
        volatile boolean done = false;
        /** The command closes the connection, so that the end of the stream is not a loss. */
        volatile boolean closing = false;

        Session(String host, DaemonClient client)
        {
            this.host = host;
            this.client = client;
        }

        void start()
        {
            Thread reader = new Thread(this::read, "fmpj-daemon-" + host);
            reader.setDaemon(true);
            reader.start();
        }

        /** Asks the daemon to stop the job of this connection. */
        void cancel()
        {
            if(done)
                return;

            try
            {
                if(jobId >= 0)
                {
                    client.out().cancelJob(jobId);
                    client.out().flush();
                }
                else
                {
                    // The daemon has not said the id yet: ending the connection is the only way left
                    closing = true;
                    client.close();
                    done = true;
                }
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "The job cannot be cancelled in the daemon: host=" + host + ", reason=" + e);
            }
        }

        private void read()
        {
            FrameReader in = client.in();
            long lastReceived = System.nanoTime();
            long limitNanos = connector.heartbeatMillis() * (long) FMPJConfig.HEARTBEATS_BEFORE_LOSS * 1_000_000L;

            try
            {
                // Twice per interval, so that the heartbeat of this end goes out when it is due whatever the daemon sends
                client.socket().setSoTimeout(Math.max(1, connector.heartbeatMillis() / 2));

                while(true)
                {
                    FrameType type;

                    if(System.nanoTime() - client.out().lastFlushNanos() >= connector.heartbeatMillis() * 1_000_000L)
                    {
                        client.out().heartbeat();
                        client.out().flush();
                    }

                    try
                    {
                        type = in.next();
                        lastReceived = System.nanoTime();
                    }
                    catch(SocketTimeoutException e)
                    {
                        long silent = System.nanoTime() - lastReceived;

                        if(silent >= limitNanos)
                        {
                            lose("no data for " + Math.max(1, Math.round(silent / 1e9)) + " s");
                            return;
                        }

                        continue;
                    }

                    switch(type)
                    {
                        case JOB_ACCEPTED:
                            jobId = in.payload().getLong();
                            publish(new Event(Kind.ACCEPTED, this, null, 0, 0, 0, jobId));
                            break;

                        case RANK_OUTPUT:
                        {
                            int rank = in.payload().getInt();
                            int length = in.length() - 4;
                            byte[] text = new byte[length];
                            in.payload().get(text);
                            publish(new Event(Kind.OUTPUT, this, new String(text, StandardCharsets.UTF_8), rank, 0, 0, 0));
                            break;
                        }

                        case RANK_EXITED:
                        {
                            int rank = in.payload().getInt();
                            int code = in.payload().getInt();
                            publish(new Event(Kind.EXITED, this, null, rank, code, in.payload().getLong(), 0));
                            break;
                        }

                        case JOB_FINISHED:
                            publish(new Event(Kind.FINISHED, this, null, 0, 0, 0, 0));
                            done = true;
                            return;

                        case ERROR:
                            publish(new Event(Kind.REFUSED, this, in.refusal().getMessage(), 0, 0, 0, 0));
                            done = true;
                            return;

                        case HEARTBEAT:
                            break;

                        default:
                            lose("the daemon sent a frame of type " + type + " that a job does not expect");
                            return;
                    }
                }
            }
            catch(EOFException e)
            {
                if(!closing)
                    lose("the daemon closed the connection");
            }
            catch(IOException e)
            {
                if(!closing)
                    lose(e instanceof java.net.SocketException ? "connection reset" : e.toString());
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        }

        private void lose(String reason)
        {
            try
            {
                publish(new Event(Kind.LOST, this, reason, 0, 0, 0, 0));
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            finally
            {
                done = true;
            }
        }

        private void publish(Event event) throws InterruptedException
        {
            events.put(event);
        }
    }

    private final DaemonConnector connector;
    private final int port;
    private final int maxParallel;
    private final JobSpec spec;
    private final Allocation allocation;
    private final PrintStream out;
    private final PrintStream err;
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    /** Bounded, so that a terminal that is slower than the daemons slows the daemons down (the connections stop being read) and not the memory of this process. */
    private final BlockingQueue<Event> events = new ArrayBlockingQueue<>(64);

    /** @param maxParallel the most nodes whose daemon is connected to and given its ranks at the same time */
    DaemonJob(DaemonConnector connector, int port, int maxParallel, JobSpec spec, Allocation allocation, PrintStream out, PrintStream err)
    {
        this.connector = connector;
        this.port = port;
        this.maxParallel = maxParallel;
        this.spec = spec;
        this.allocation = allocation;
        this.out = out;
        this.err = err;
    }

    /** @return the exit code of the job: that of the first rank that failed, 1 if it ended for another reason, 0 if it succeeded */
    int run()
    {
        open();

        int expected = spec.nprocs();
        int terminated = 0, arrival = 0;
        Exit failure = null;
        String failureHost = null;
        boolean aborted = false;
        boolean otherFailure = false;
        long deadline = Long.MAX_VALUE;

        LOG.log(Level.DEBUG, () -> "Waiting for the output of the job: daemons=" + sessions.size() + ", ranks=" + expected);

        try
        {
            while(!allDone())
            {
                Event event = events.poll(100, TimeUnit.MILLISECONDS);

                if(event == null)
                {
                    if(System.nanoTime() > deadline)
                    {
                        LOG.log(Level.WARNING, "The daemons did not confirm the end of the job in time");
                        break;
                    }

                    continue;
                }

                switch(event.kind)
                {
                    case OUTPUT:
                        out.print(event.text);
                        out.flush();
                        break;

                    case ACCEPTED:
                        final Event accepted = event;
                        LOG.log(Level.INFO, () -> "Daemon accepted the job: host=" + accepted.session.host + ", job=" + accepted.id);
                        break;

                    case EXITED:
                        if(aborted)
                            break;

                        arrival++;
                        terminated++;
                        final Event exited = event;
                        final int order = arrival;
                        LOG.log(exited.code == 0 ? Level.INFO : Level.WARNING, () -> "Rank exited: job=" + exited.session.jobId + ", host=" + exited.session.host
                                + ", rank=" + exited.rank + ", exitCode=" + exited.code + ", elapsedMs=" + exited.millis + ", arrival=" + order);

                        if(event.code != 0)
                        {
                            failure = new Exit(event.rank, event.rank, event.code);
                            failureHost = event.session.host;
                            aborted = true;
                            err.println(ProcessSupervisor.abortMessage(failure, failureHost, expected - terminated));
                        }
                        else if(terminated == expected)
                            deadline = System.nanoTime() + connector.timeoutMillis() * 1_000_000L;

                        break;

                    case REFUSED:
                        if(!aborted)
                        {
                            aborted = true;
                            otherFailure = true;
                            err.println("Job aborted: the daemon on host " + event.session.host + " refused the job: " + event.text);
                            LOG.log(Level.ERROR, () -> "A daemon refused the job: host=" + event.session.host + ", reason=" + event.text);
                        }

                        break;

                    case LOST:
                        if(!aborted)
                        {
                            aborted = true;
                            otherFailure = true;
                            err.println("Job aborted: lost the connection to the daemon on host " + event.session.host + " (" + event.text + ")");
                            LOG.log(Level.ERROR, () -> "Connection with a daemon lost: host=" + event.session.host + ", reason=" + event.text);
                        }

                        break;

                    case FINISHED:
                        break;
                }

                if(aborted && deadline == Long.MAX_VALUE)
                {
                    cancelAll();
                    deadline = System.nanoTime() + CANCEL_WAIT_MILLIS * 1_000_000L;
                }
            }
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
            cancelAll();
        }
        finally
        {
            closeAll();
        }

        if(failure != null)
            return failure.code();

        if(otherFailure)
            return 1;

        if(terminated < expected)
        {
            // The daemons finished the job without all its ranks having ended: cancelled from here, or something is wrong
            final int ended = terminated;
            LOG.log(Level.WARNING, () -> "The job ended before all its ranks reported their end: reported=" + ended + ", ranks=" + expected);
            return 1;
        }

        return 0;
    }

    /** What the command does when it is told to stop (Ctrl-C): ask the daemons to cancel the job and wait, a little, until they have. */
    void cancelAndWait(long millis)
    {
        cancelAll();
        long deadline = System.nanoTime() + millis * 1_000_000L;

        while(!allDone() && System.nanoTime() < deadline)
        {
            try
            {
                Thread.sleep(20);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void cancelAll()
    {
        for(Session session : sessions)
            session.cancel();
    }

    private boolean allDone()
    {
        return !sessions.isEmpty() && sessions.stream().allMatch(s -> s.done) && events.isEmpty();
    }

    private void closeAll()
    {
        for(Session session : sessions)
        {
            session.closing = true;
            session.client.close();
        }
    }

    /** A node whose daemon could not be connected to or given its order: it says which, and why. */
    private static final class OpenFailure extends RuntimeException
    {
        private static final long serialVersionUID = 1L;

        final String host;

        OpenFailure(String host, IOException cause)
        {
            super(cause);
            this.host = host;
        }

        @Override
        public synchronized IOException getCause()
        {
            return (IOException) super.getCause();
        }
    }

    /**
     * Connects to the daemon of every node and asks it to start its ranks, {@code maxParallel} nodes at a time. If one cannot be reached
     * the others are cancelled, including those that were opened while it failed. The node that is reported is the first of the list
     * that failed.
     */
    private void open()
    {
        List<Allocation.Node> nodes = new ArrayList<>(allocation.usedNodes());
        /* Every connection that a thread has made, whether its node has been reported yet or not: all of them must be cancelled if the job is given up */
        List<Session> connected = new CopyOnWriteArrayList<>();
        AtomicBoolean abandoned = new AtomicBoolean();

        try
        {
            NodeTasks.forEachOrdered(nodes, maxParallel, node -> start(node, connected, abandoned), (node, session) ->
            {
                sessions.add(session);
                session.start();
            });
        }
        catch(OpenFailure failure)
        {
            /* A thread that connects after this point sees the flag after it has added its session, so it closes it itself; one that did before is in the list */
            abandoned.set(true);

            for(Session session : connected)
                if(!sessions.contains(session))
                    sessions.add(session);

            cancelAll();
            waitForCancellation();
            closeAll();
            throw new FMPJRuntimeException(describe(failure.host, failure.getCause()), failure.getCause());
        }
    }

    /** Connects to the daemon of a node and sends it the order to start its ranks. */
    private Session start(Allocation.Node node, List<Session> connected, AtomicBoolean abandoned)
    {
        try
        {
            DaemonClient client = connector.connect(node.name(), port);
            Session session = new Session(node.name(), client);
            connected.add(session);

            if(abandoned.get())
            {
                session.closing = true;
                session.done = true;
                client.close();
                throw new OpenFailure(node.name(), new IOException("the job was given up before the order was sent"));
            }

            // The first thing on the connection travels in the packet of the proof of the client
            client.out().send(FrameType.START_JOB, StartJobCodec.encode(spec, node.ranks(), allocation.hosts()));
            client.out().flush();

            final int[] ranks = node.ranks();
            LOG.log(Level.DEBUG, () -> "Start job order sent to the daemon: host=" + node.name() + ", ranks=" + java.util.Arrays.toString(ranks));

            return session;
        }
        catch(IOException e)
        {
            throw new OpenFailure(node.name(), e);
        }
    }

    private void waitForCancellation()
    {
        long deadline = System.nanoTime() + CANCEL_WAIT_MILLIS * 1_000_000L;

        while(!sessions.stream().allMatch(s -> s.done) && System.nanoTime() < deadline)
        {
            try
            {
                Thread.sleep(20);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** The message that a user gets when a daemon cannot be used to start the job. */
    private String describe(String host, IOException e)
    {
        String where = "at machine <" + host + "> and port <" + port + ">";

        if(e instanceof UnknownHostException)
            return "Cannot connect to the daemon " + where + ": the host is unknown";

        if(e instanceof RefusedException)
        {
            RefusedException refusal = (RefusedException) e;

            if(refusal.code() == ErrorCode.AUTH)
                return "The daemon " + where + " rejected the secret of this client: check that the secret file is the same on both machines";

            return "The daemon " + where + " refused the client: " + refusal.getMessage();
        }

        if(e instanceof ProtocolException)
        {
            ProtocolException problem = (ProtocolException) e;
            return problem.code() == ErrorCode.AUTH || problem.code() == ErrorCode.VERSION ? "The daemon " + where + " cannot be used: " + problem.getMessage()
                    : "What listens " + where + " is not a FastMPJ daemon (" + problem.getMessage() + "). Please make sure that the machine is running the daemon";

        }

        return "Cannot connect to the daemon " + where + ". Please make sure that the machine is reachable and running the daemon";
    }
}
