package es.udc.gac.fastmpj.runtime;

import java.io.IOException;
import java.net.UnknownHostException;

import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonClient;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;

/** What the commands that manage daemons do to one of them, with the same words for every command. */
final class DaemonOps
{
    /** How long a command waits for a daemon that has been told to stop to stop answering. */
    private static final long STOP_WAIT_MILLIS = 10_000;

    private DaemonOps()
    {}

    /** What came of an order to one daemon. */
    static final class Outcome
    {
        enum Kind
        {
            /** The order was carried out; {@link #count} is what it says (the jobs killed). */
            DONE,
            /** There is no daemon, or it did not answer. */
            NOT_RUNNING,
            /** A daemon that this client cannot use. */
            REFUSED,
            UNKNOWN_HOST
        }

        final Kind kind;
        final String detail;
        final int count;

        Outcome(Kind kind, String detail, int count)
        {
            this.kind = kind;
            this.detail = detail;
            this.count = count;
        }

        boolean done()
        {
            return kind == Kind.DONE;
        }
    }

    /** Stops the daemon and waits until it no longer answers. If the thread is interrupted while it waits, the order has been given: it stops waiting and keeps the interruption. */
    static Outcome stop(DaemonConnector connector, String host, int port)
    {
        try(DaemonClient client = connector.connect(host, port))
        {
            client.ping();
            client.stop();
        }
        catch(UnknownHostException e)
        {
            return new Outcome(Outcome.Kind.UNKNOWN_HOST, "", 0);
        }
        catch(IOException e)
        {
            return failure(connector.classify(e, host, port));
        }

        long deadline = System.nanoTime() + STOP_WAIT_MILLIS * 1_000_000L;

        try
        {
            while(connector.probe(host, port).status() == Probe.Status.RUNNING && System.nanoTime() < deadline)
                Thread.sleep(50);
        }
        catch(UnknownHostException e)
        {
            // it resolved a moment ago
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }

        return new Outcome(Outcome.Kind.DONE, "", 0);
    }

    /** Kills the job with that id, or all the jobs with 0, of the daemon. */
    static Outcome kill(DaemonConnector connector, String host, int port, long jobId)
    {
        try(DaemonClient client = connector.connect(host, port))
        {
            return new Outcome(Outcome.Kind.DONE, "", client.kill(jobId));
        }
        catch(UnknownHostException e)
        {
            return new Outcome(Outcome.Kind.UNKNOWN_HOST, "", 0);
        }
        catch(IOException e)
        {
            return failure(connector.classify(e, host, port));
        }
    }

    private static Outcome failure(Probe probe)
    {
        return new Outcome(probe.status() == Probe.Status.REFUSED ? Outcome.Kind.REFUSED : Outcome.Kind.NOT_RUNNING, probe.detail(), 0);
    }
}
