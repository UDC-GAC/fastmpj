package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.util.List;

import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Exit;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Result;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameWriter;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.JobInfo;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJob;

/**
 * A job that a daemon runs for a client: its processes, the thread that supervises them and relays their output, and the way to
 * stop it. The thread ends the job always with a {@code JobFinished} frame, which is what the client waits for before it goes.
 */
final class RunningJob implements Runnable
{
    private static final System.Logger LOG = FMPJLogging.getLogger(RunningJob.class);

    /** Why the job was stopped from outside. */
    enum Reason
    {
        NONE,
        /** The client that started it asked for it: it does not need to be told which ranks died. */
        OWNER,
        /** The client is gone: there is nobody to tell. */
        LOST,
        /** Another connection killed it (fmpjdkilljobs), so its client is told. */
        KILLED,
        /** The daemon is stopping. */
        SHUTDOWN
    }

    private final long id;
    private final StartJob request;
    private final String client;
    private final FrameWriter out;
    private final DaemonServer.ProcessFactory factory;
    private final Runnable whenFinished;
    private final Thread thread;
    private final long startedMillis = System.currentTimeMillis();
    private volatile boolean finished = false;
    private volatile Reason reason = Reason.NONE;

    RunningJob(long id, StartJob request, String client, FrameWriter out, DaemonServer.ProcessFactory factory, Runnable whenFinished)
    {
        this.id = id;
        this.request = request;
        this.client = client;
        this.out = out;
        this.factory = factory;
        this.whenFinished = whenFinished;
        this.thread = new Thread(this, "fmpjd-job-" + id);
        this.thread.setDaemon(true);
    }

    long id()
    {
        return id;
    }

    String client()
    {
        return client;
    }

    boolean finished()
    {
        return finished;
    }

    void start()
    {
        thread.start();
    }

    JobInfo info()
    {
        int[] ranks = request.ranks();
        int first = Integer.MAX_VALUE, last = Integer.MIN_VALUE;

        for(int rank : ranks)
        {
            first = Math.min(first, rank);
            last = Math.max(last, rank);
        }

        return new JobInfo(id, first, last, startedMillis, client);
    }

    /** Stops the job and waits until its processes are dead and its thread has finished. */
    void cancel(Reason why)
    {
        if(finished)
            return;

        synchronized(this)
        {
            if(reason == Reason.NONE)
                reason = why;
        }

        thread.interrupt();

        try
        {
            thread.join();
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void run()
    {
        long begin = System.nanoTime();

        try
        {
            List<Process> processes;
            List<String> notices = new java.util.ArrayList<>();

            try
            {
                processes = factory.start(request, notices::add);
            }
            catch(IOException | RuntimeException e)
            {
                LOG.log(Level.ERROR, () -> "The processes of a job cannot be started: job=" + id + ", ranks=" + java.util.Arrays.toString(request.ranks()), e);
                sendError("the daemon cannot start the processes of the job: " + e.getMessage());
                return;
            }

            final int created = processes.size();
            LOG.log(Level.INFO, () -> "Job processes created: job=" + id + ", processes=" + created + ", ranks=" + java.util.Arrays.toString(request.ranks()));

            if(reason != Reason.NONE)
            {
                // Stopped while the processes were being started
                processes.forEach(Process::destroyForcibly);
                return;
            }

            FrameOutput output = new FrameOutput(out, begin, request.spec().tagOutput());

            // What the starter has to tell the user comes first, as a line of the first rank of this machine
            try
            {
                for(String notice : notices)
                    output.line(notice, request.ranks()[0]);
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "A notice cannot be gathered for the client: job=" + id + ", reason=" + e);
            }

            Result result = ProcessSupervisor.supervise(ProcessSupervisor.Watched.of(request.spec(), request.ranks(), processes), output);

            // A job that is stopped from outside tells the client which of its ranks died, unless the client asked for it
            if(result.stopped() && reason != Reason.OWNER)
            {
                for(Exit exit : result.killedExits())
                {
                    LOG.log(Level.DEBUG, () -> "Rank stopped: job=" + id + ", rank=" + exit.firstRank() + ", exitCode=" + exit.code() + ", reason=" + reason);

                    try
                    {
                        out.rankExited(exit.firstRank(), exit.code(), output.elapsedMillis(exit));
                    }
                    catch(IOException e)
                    {
                        break;
                    }
                }
            }

            LOG.log(Level.INFO, () -> "Job finished: job=" + id + ", stopped=" + result.stopped() + ", reason=" + reason);
        }
        catch(RuntimeException e)
        {
            LOG.log(Level.ERROR, () -> "The job failed in the daemon: job=" + id, e);
        }
        finally
        {
            try
            {
                out.send(FrameType.JOB_FINISHED);
                out.flush();
            }
            catch(IOException e)
            {
                LOG.log(Level.DEBUG, () -> "The end of the job cannot be told to the client: job=" + id + ", reason=" + e);
            }

            finished = true;
            whenFinished.run();
        }
    }

    private void sendError(String message)
    {
        try
        {
            out.error(ErrorCode.UNSUPPORTED, message);
            out.flush();
        }
        catch(IOException e)
        {
            LOG.log(Level.DEBUG, () -> "The error cannot be told to the client: job=" + id + ", reason=" + e);
        }
    }
}
