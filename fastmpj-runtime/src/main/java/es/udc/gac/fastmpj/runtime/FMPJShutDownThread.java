package es.udc.gac.fastmpj.runtime;

import java.util.List;

/** What a job does when the client is told to stop (Ctrl-C, SIGTERM): cancel it in the daemons, which kill its processes, and stop the daemons that it started. */
class FMPJShutDownThread extends Thread
{
    /** The most that the daemons are given to confirm that the job is cancelled. */
    private static final long CANCEL_WAIT_MILLIS = 10_000;

    private final DaemonJob job;
    private final int port;
    private final List<String> startedDaemons;
    private volatile boolean started = false;

    /**
     * @param job            the job that runs on the daemons
     * @param port           the port of the daemons
     * @param startedDaemons the machines where the job started a daemon, which it also stops; none if it did not start any
     */
    FMPJShutDownThread(DaemonJob job, int port, List<String> startedDaemons)
    {
        this.job = job;
        this.port = port;
        this.startedDaemons = startedDaemons;
    }

    /** True once the thread has begun to run, which is when the job can no longer take it out of the shutdown hooks. */
    boolean hasStarted()
    {
        return started;
    }

    @Override
    public void run()
    {
        started = true;
        FMPJTrace.OUTPUT = false;

        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("# FastMPJ Runtime: Caught signal!");
        System.out.print("# FastMPJ Runtime: Killing processes...");

        /* Each daemon is asked to cancel the job and kill its processes; they are given a little time to say that they have */
        job.cancelAndWait(CANCEL_WAIT_MILLIS);

        System.out.println("DONE");
        System.out.println(FMPJRuntimeUtil.getSeparator());

        if(!startedDaemons.isEmpty())
        {
            /* Stopping the daemons that this job started */
            FMPJAllExit.DETAILED_OUTPUT = false;
            FMPJAllExit.stopDaemons(startedDaemons, port, startedDaemons.size());
        }
    }
}
