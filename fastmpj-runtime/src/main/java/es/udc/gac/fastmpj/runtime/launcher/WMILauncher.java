package es.udc.gac.fastmpj.runtime.launcher;

import java.io.File;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;

final class WMILauncher extends Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(WMILauncher.class);
    private static final String LAUNCHER = "cscript.exe";
    // The banner of cscript would be part of the error that the user reads
    private static final String LAUNCHER_OPTIONS = "//Nologo";
    private Boolean available = null;
    private String launcherCommand;
    private final String vbscript;

    WMILauncher(FMPJConfig config, Map<String, String> env)
    {
        super(config, env);

        /*
         * FMPJ_HOME/bin/fmpjd.vbs /Command:java_command /Class:java_class+arguments /Hostname:machine
         *
         * The Java classpath is set in vbscript
         *
         */
        this.vbscript = config.binDir()+"fmpjd.vbs";
        this.arguments = null;
    }

    @Override
    public Nodes discover(String machineFile, int defaultSlots)
    {
        return fromHostfile(machineFile, defaultSlots);
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        List<String> launchCommand;
        String args = LaunchCommands.arguments(arguments, port);

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.MAC_OS:
            case FMPJRuntimeUtil.UNIX_OS:
            {
                throw new FMPJConfigException("WMI bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                launchCommand = cscriptCommand(machine, port);
            }break;

            default:
            {
                throw new FMPJConfigException("WMI bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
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
        return new ProcessExit().failed(processes[daemon], false, daemon, error);
    }

    /* cscript vbscript /Command:java_command /Class:java_class+arguments /Hostname:machine CSCRIPT_OPTIONS */
    List<String> cscriptCommand(String machine, int port)
    {
        return LaunchCommands.cscript(launcherCommand, this.vbscript, LAUNCHER_OPTIONS, machine, this.application, java_class, LaunchCommands.arguments(arguments, port));
    }

    /*
     * The script that starts the daemon through WMI takes about twenty seconds to report that the machine cannot be reached, and the boot
     * gives up on a daemon sooner, so the cause that is most likely is said here. The text names no machine: the line that shows it starts with one.
     */
    @Override
    public String timeoutHint()
    {
        return "WMI did not start the daemon in time. If that machine is up, its firewall probably blocks WMI: on it, as administrator, run "
                + "Enable-NetFirewallRule -DisplayGroup \"Windows Management Instrumentation (WMI)\". "
                + "To see the exact error, run: cscript //nologo " + vbscript + " /Hostname:<machine>";
    }

    @Override
    public boolean isAvailable()
    {
        if(available == null)
            available = checkWMI();

        return available;
    }

    @Override
    public String toString()
    {
        return "WMI";
    }

    private boolean checkWMI()
    {
        if(FMPJRuntimeUtil.OS != FMPJRuntimeUtil.WINDOWS_OS)
        {
            this.notAvailable = "WMI was selected but this method is only available on Windows-based operating systems";
            return false;
        }

        String windir = variables.get("windir");

        if(windir == null)
        {
            this.notAvailable = "WMI was selected but the %windir% environment variable is not set. This is probably a setup issue";
            return false;
        }

        File file = new File(windir+FMPJRuntimeUtil.OS_SLASH+"system32", LAUNCHER);

        if (!file.exists())
        {
            this.notAvailable = "WMI was selected but \""+LAUNCHER+"\" is not found in "+windir+FMPJRuntimeUtil.OS_SLASH+"system32";
            return false;
        }

        launcherCommand = windir+FMPJRuntimeUtil.OS_SLASH+"system32"+FMPJRuntimeUtil.OS_SLASH+LAUNCHER;

        LOG.log(Level.DEBUG, () -> "WMI is available: launcher=" + launcherCommand + ", script=" + vbscript);

        return true;
    }
}
