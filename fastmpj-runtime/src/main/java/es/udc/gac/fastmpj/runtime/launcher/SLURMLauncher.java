package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

final class SLURMLauncher extends Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(SLURMLauncher.class);
    private static final String LAUNCHER = "srun";
    private static final String LAUNCHER_OPTIONS = "--kill-on-bad-exit --immediate --quiet";

    private final ProcessExit srunExit = new ProcessExit();
    private SlurmEnvironment job = null;

    SLURMLauncher(FMPJConfig config, Map<String, String> env)
    {
        super(config, env);

        /* DEFAULT (See Launcher class) */
    }

    @Override
    public boolean isScheduler()
    {
        return true;
    }

    @Override
    public Nodes discover(String machineFile, int defaultSlots)
    {
        if(!isAvailable())
            throw new FMPJConfigException(getNotAvailableReason());

        List<FMPJMachine> machines = SlurmAllocation.parse(job.nodeList, job.tasksPerNode, job.nnodes, job.ntasks);
        int ntasks = job.ntasks;

        /* SLURM sets SLURM_NTASKS only if the job asked for a number of tasks (salloc -N 2 does not) */
        if(ntasks == -1)
        {
            ntasks = 0;

            for(FMPJMachine machine: machines)
                ntasks += machine.getSlots();
        }

        return new Nodes(machines, ntasks);
    }

    @Override
    public void remoteSpawn(String[] machines, int port, String[] error)
    {
        processes = new Process[1];
        ProcessBuilder pb = null;
        int nlaunched = 0;
        Exception failure = null;

        try
        {
            /* Getting specific launch remote command */
            List<String> launchCommand = getLaunchCommand(machines,port);

            if(launchCommand == null)
                error[0] = "Fatal error in "+this.toString()+" launcher. Error code #1";
            else
            {
                pb = new ProcessBuilder(launchCommand);
                pb = pb.redirectErrorStream(true);

                if(pb == null)
                    error[0] = "Fatal error in "+this.toString()+" launcher. Error code #2";
                else
                {
                    /* Starting the processes on machines */
                    processes[0] = pb.start();

                    if(processes[0] == null)
                        error[0] = "Fatal error in "+this.toString()+" launcher. Error code #3";
                    else
                        nlaunched++;
                }
            }
        }
        catch (Exception e)
        {
            processes[0] = null;
            error[0] = e.getMessage();
            failure = e;
        }

        for(int i=1;i<machines.length;i++)
        {
            if(machines[i] != null)
            {
                error[i] = error[0];
                nlaunched++;
            }
        }

        /* A single srun starts the daemons of all the machines, so they succeed or fail together */
        final int launched = nlaunched;

        if(error[0] == null)
            LOG.log(Level.INFO, () -> "Daemon launch finished: daemons=" + launched + ", port=" + port + ", launcher=" + this);
        else
            LOG.log(Level.WARNING, "Daemon launch failed: nodes=" + machines.length + ", port=" + port + ", launcher=" + this + ", reason=" + error[0], failure);
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        throw new FMPJRuntimeException("Unsupported!");
    }

    private List<String> getLaunchCommand(String[] machines, int port)
    {
        List<String> launchCommand;
        String args = LaunchCommands.arguments(arguments, port);

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.MAC_OS:
            case FMPJRuntimeUtil.UNIX_OS:
            {
                /* srun SRUN_OPTIONS --nodes N --ntasks n --nodelist nodelist application [arguments] */
                launchCommand = LaunchCommands.srun(LAUNCHER, LAUNCHER_OPTIONS, machines, application, args);
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                throw new FMPJConfigException("SLURM bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }

            default:
            {
                throw new FMPJConfigException("SLURM bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }
        }
        /* END OS-dependant code */

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "Launch command built: " + launchCommand);

        return launchCommand;
    }

    @Override
    public boolean failed(int daemon, String[] error)
    {
        /*
         * srun is used with -K, --kill-on-bad-exit option, which means:
         *
         * Terminate a job if any task exits with a non-zero exit code.
         *
         * This launcher only needs one process, as all daemons are launched
         * using one srun command: if it has terminated, at least one daemon has failed
         */
        return srunExit.failed(processes[0], true, daemon, error);
    }

    @Override
    public String toString()
    {
        return "SLURM";
    }

    @Override
    public boolean isAvailable()
    {
        if(job == null)
        {
            /* Check if we are under SLURM job scheduler by looking at several environment variables */
            try
            {
                job = SlurmEnvironment.read(variables);
            }
            catch(IllegalArgumentException e)
            {
                this.notAvailable = e.getMessage();
                return false;
            }

            LOG.log(Level.DEBUG, () -> "SLURM environment: SLURM_JOB_ID=" + job.jobId + ", SLURM_JOB_NODELIST=" + job.nodeList
                    + ", SLURM_TASKS_PER_NODE=" + job.tasksPerNode + ", SLURM_NNODES=" + job.nnodes + ", SLURM_NTASKS=" + job.ntasks
                    + ", SLURM_CPUS_PER_TASK=" + job.cpusPerTask + ", launcher=" + LAUNCHER);
        }

        return true;
    }
}
