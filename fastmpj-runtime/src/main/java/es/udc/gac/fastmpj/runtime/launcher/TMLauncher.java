package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.System.Logger.Level;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

final class TMLauncher extends Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(TMLauncher.class);
    private Boolean available = null;
    // The native code (tm.c) reads argc, argv, env and lastPolled by name
    private String[] argv = null;
    private String[] env = null;
    private int argc;
    private boolean[] daemonFailed;
    private boolean[] daemonPolled;
    private int lastPolled = -1;

    TMLauncher(FMPJConfig config, Map<String, String> env)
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
        String nodefile = variables.get("PBS_NODEFILE");

        if(nodefile == null)
            throw new FMPJConfigException("PBS/Torque was selected but the $PBS_NODEFILE environment variable is not set. This is a fatal error");

        List<FMPJMachine> machines = HostFiles.readNodeFile(nodefile);
        int nprocs = 0;

        for(FMPJMachine machine: machines)
            nprocs += machine.getSlots();

        return new Nodes(machines, nprocs);
    }

    @Override
    public void remoteSpawn(String[] machines, int port, String[] error)
    {
        int nlaunched = 0;
        int nfailed = 0;
        int nodeid;
        int rc;
        int[] nodeIds = HostFiles.readNodeIds(variables.get("PBS_NODEFILE"));

        setup(port);

        daemonFailed = new boolean[machines.length];
        daemonPolled = new boolean[machines.length];

        rc = TM_Init(machines.length);
        if(rc != 0)
        {
            LOG.log(Level.ERROR, "tm_init failed: daemons=" + machines.length + ", returnCode=" + rc);

            for(int i=0;i<machines.length;i++)
            {
                if(machines[i] != null)
                {
                    error[i] = "tm_init() failed with error code "+rc;
                    daemonFailed[i] = true;
                    daemonPolled[i] = false;
                }
            }
            return;
        }

        for(int i=0;i<machines.length;i++)
        {
            daemonFailed[i] = false;
            daemonPolled[i] = false;

            if(machines[i] != null)
            {
                nodeid = nodeIds[i];

                if(LOG.isLoggable(Level.DEBUG))
                    LOG.log(Level.DEBUG, "Starting a daemon: machine=" + machines[i] + ", nodeid=" + nodeid);

                /* Starting the process on machines[i] */
                rc = TM_Spawn(nodeid, nlaunched);

                if(rc != 0)
                {
                    daemonFailed[i] = true;
                    error[i] = "tm_spawn() failed with error code "+rc;
                    nfailed++;
                    LOG.log(Level.WARNING, "tm_spawn failed: machine=" + machines[i] + ", nodeid=" + nodeid + ", returnCode=" + rc);
                }
                nlaunched++;
            }
        }

        final int launched = nlaunched - nfailed;
        final int failed = nfailed;
        LOG.log(failed == 0 ? Level.INFO : Level.WARNING, () -> "Daemon launch finished: launched=" + launched + ", failed=" + failed
                + ", port=" + port + ", launcher=" + this);
    }

    private void setup(int port)
    {
        String[] tokens = null;
        String args;

        tokens = environment.trim().split(";");
        env = new String[tokens.length];

        for(int i=0;i<tokens.length;i++)
            env[i] = (tokens[i].trim().split("export "))[1];

        if(arguments!=null)
            args = new String(arguments+" -p "+port);
        else
            args = "-p "+port;

        tokens = args.trim().split(" ");
        argv = new String[tokens.length+1];

        argv[0] = application;

        for(int i=0;i<tokens.length;i++)
            argv[i+1] = tokens[i];

        argc = argv.length;

        LOG.log(Level.DEBUG, () -> "TM spawn arguments: argv=" + Arrays.toString(argv) + ", env=" + Arrays.toString(env));
    }

    @Override
    public void finalizeSpawn()
    {
        TM_Finalize();
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        throw new FMPJRuntimeException("Unsupported!");
    }

    @Override
    public boolean failed(int daemon, String[] error)
    {
        int rc;

        if(daemonPolled[daemon])
            return  daemonFailed[daemon];

        lastPolled = -1;

        rc = TM_Poll();

        if(LOG.isLoggable(Level.TRACE))
            LOG.log(Level.TRACE, "tm_poll returned: daemon=" + lastPolled + ", returnCode=" + rc);

        if(lastPolled == -1)
        {
            LOG.log(Level.ERROR, "tm_poll failed: returnCode=" + rc);

            for(int i=0;i<error.length;i++)
            {
                daemonPolled[i] = true;
                daemonFailed[i] = true;
                error[daemon] = "tm_poll() failed with error code "+rc;
            }
            return true;
        }

        daemonPolled[lastPolled] = true;

        if(rc != 0)
        {
            daemonFailed[lastPolled] = true;
            error[lastPolled] = "failed to spawn daemon with error code "+rc;
        }

        if(lastPolled == daemon)
            return daemonFailed[lastPolled];

        return false;
    }

    /* tm_poll tells that the task was started, not that it ended, so a daemon that fails (the port is taken, for instance) is seen only as a daemon that does not answer; its own
     * message goes to the error output of the job, which is where tm_spawn sends the output of its tasks. */
    @Override
    public String timeoutHint()
    {
        return "The daemon did not answer, and PBS/Torque does not report why a task ends: look for the cause in the error output of the job, where the daemon writes it";
    }

    @Override
    public String toString()
    {
        return "PBS/Torque";
    }

    @Override
    public boolean isAvailable()
    {
        if(available == null)
            available = checkTM();

        return available;
    }

    private boolean checkTM()
    {
        /* Check if we are under PBS/Torque job schedulers by looking at several environment variables */
        String pbsEnvironment = variables.get("PBS_ENVIRONMENT");
        String pbsJobId = variables.get("PBS_JOBID");
        String pbsNodefile = variables.get("PBS_NODEFILE");

        if(pbsEnvironment == null)
        {
            this.notAvailable = "PBS/Torque was selected but the $PBS_ENVIRONMENT environment variable is not set. This is probably a setup issue";
            return false;
        }

        if(pbsJobId == null)
        {
            this.notAvailable = "PBS/Torque was selected but the $PBS_JOBID environment variable is not set. Are you running your job under PBS or Torque job schedulers?";
            return false;
        }

        if(pbsNodefile == null)
        {
            this.notAvailable = "PBS/Torque was selected but the $PBS_NODEFILE environment variable is not set. This is a fatal error";
            return false;
        }

        LOG.log(Level.DEBUG, () -> "PBS/Torque environment: PBS_ENVIRONMENT=" + pbsEnvironment + ", PBS_JOBID=" + pbsJobId
                + ", PBS_NODEFILE=" + pbsNodefile);

        /* Trying loading the TM native library */
        try{
            System.loadLibrary("tm");
        }
        catch(UnsatisfiedLinkError ule)
        {
            this.notAvailable = "PBS/Torque was selected but the TM native library can not be loaded: "+ule.getMessage();
            return false;
        }

        return true;
    }

    private native int TM_Init(int ndaemons);
    private native int TM_Spawn(int nodeid, int nlaunched);
    private native int TM_Poll();
    private native void TM_Finalize();
}
