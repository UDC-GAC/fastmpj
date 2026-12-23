package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;

final class GridEngineLauncher extends Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(GridEngineLauncher.class);
    private static final String LAUNCHER = "qrsh";
    private static final String LAUNCHER_OPTIONS = "-inherit -nostdin -V";
    private Boolean available = null;
    private String launcherCommand;
    private String peHostfile;
    private int nslots;
    private int nhosts;

    GridEngineLauncher(FMPJConfig config, Map<String, String> env)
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

        if(nhosts == 0)
            throw new FMPJRuntimeException("No hosts were found in the Grid Engine Parallel Environment: $NHOSTS <"+nhosts+">");

        if(nslots == 0)
            throw new FMPJRuntimeException("No slots were found in the Grid Engine Parallel Environment: $NSLOTS <"+nslots+">");

        return new Nodes(HostFiles.readPeHostfile(peHostfile, nhosts, nslots), nslots);
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        List<String> launchCommand;

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.MAC_OS:
            case FMPJRuntimeUtil.UNIX_OS:
            {
                /* qrsh QRSH_OPTIONS machine environment;application [arguments] */
                launchCommand = LaunchCommands.qrsh(launcherCommand, LAUNCHER_OPTIONS, machine,
                        LaunchCommands.forLoginShell(unixDaemonCommand(port)));
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                throw new FMPJConfigException("Grid Engine bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }

            default:
            {
                throw new FMPJConfigException("Grid Engine bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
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
        return new ProcessExit().failed(processes[daemon], true, daemon, error);
    }

    @Override
    public String toString()
    {
        return "GRID_ENGINE";
    }

    @Override
    public boolean isAvailable()
    {
        if(available == null)
            available = checkGridEngine();

        return available;
    }

    private boolean checkGridEngine()
    {
        /* Check if we are under Grid Engine job scheduler and within a parallel environment by looking at several environment variables */
        String sgeRoot = variables.get("SGE_ROOT");
        String sgeArch = variables.get("SGE_ARCH");
        String jobId = variables.get("JOB_ID");
        String peHostfile = variables.get("PE_HOSTFILE");
        String nslots = variables.get("NSLOTS");
        String nhosts = variables.get("NHOSTS");

        if(sgeRoot == null)
        {
            this.notAvailable = "Grid Engine was selected but the $SGE_ROOT environment variable is not set. This is probably a setup issue";
            return false;
        }

        if(sgeArch == null)
        {
            this.notAvailable = "Grid Engine was selected but the $SGE_ARCH environment variable is not set. This is probably a setup issue";
            return false;
        }

        if(jobId == null)
        {
            this.notAvailable = "Grid Engine was selected but the $JOB_ID environment variable is not set. Are you running your job under the Grid Engine job scheduler?";
            return false;
        }

        if(peHostfile == null)
        {
            this.notAvailable = "The $PE_HOSTFILE environment variable is not set. You may not be running your job under a Grid Engine Parallel Environment (-pe option)";
            return false;
        }

        if(nslots == null)
        {
            this.notAvailable = "Grid Engine was selected but the $NSLOTS environment variable is not set. This is probably a setup issue";
            return false;
        }

        if(nhosts == null)
        {
            this.notAvailable = "Grid Engine was selected but the $NHOSTS environment variable is not set. This is probably a setup issue";
            return false;
        }

        this.peHostfile = peHostfile;
        this.nslots = Integer.parseInt(nslots.trim());
        this.nhosts = Integer.parseInt(nhosts.trim());

        launcherCommand = sgeRoot+FMPJRuntimeUtil.OS_SLASH+"bin"+FMPJRuntimeUtil.OS_SLASH+sgeArch+FMPJRuntimeUtil.OS_SLASH+LAUNCHER;

        LOG.log(Level.DEBUG, () -> "Grid Engine environment: SGE_ROOT=" + sgeRoot + ", SGE_ARCH=" + sgeArch + ", JOB_ID=" + jobId
                + ", PE_HOSTFILE=" + peHostfile + ", NSLOTS=" + this.nslots + ", NHOSTS=" + this.nhosts + ", launcher=" + launcherCommand);

        return true;
    }
}
