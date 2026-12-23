package es.udc.gac.fastmpj.runtime.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.SecretStore;

final class SSHLauncher extends Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(SSHLauncher.class);
    private static final String LAUNCHER = "ssh";
    private static final String LAUNCHER_OPTIONS = null;
    private Boolean available = null;
    private String launcherCommand;
    private String location;

    SSHLauncher(FMPJConfig config, Map<String, String> env)
    {
        super(config, env);

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.MAC_OS:
            case FMPJRuntimeUtil.UNIX_OS:
            {
                /* DEFAULT (See Launcher class) */
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                /*
                 * FMPJ_HOME\bin\fmpjd.bat
                 */
                this.application = "fmpjd.bat";
                this.location = config.binDir();
                this.arguments = null;
            }break;

            default:
            {
                throw new FMPJConfigException("SSH bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }
        }
        /* END OS-dependant code */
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
                /* ssh SSH_OPTIONS machine environment;application [arguments] & */
                launchCommand = LaunchCommands.ssh(launcherCommand, LAUNCHER_OPTIONS, machine, getUnixRemoteCommand(port));
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                /* ssh SSH_OPTIONS machine windows_shell "cd location&&environment&&application [arguments]" */
                launchCommand = LaunchCommands.sshWindows(launcherCommand, LAUNCHER_OPTIONS, machine, getShell(), location, environment, application, args);
            }break;

            default:
            {
                throw new FMPJConfigException("SSH bootstrap method does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }
        }
        /* END OS-dependant code */

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "Launch command built: " + launchCommand);

        return launchCommand;
    }

    /* The remote shell parses this line, so the paths, which can contain spaces, must be quoted. It mirrors
     * the command that Launcher builds in "arguments", which cannot be quoted there because the launchers
     * that do not use a shell (SLURM, TM) split it by spaces.
     *
     * The secret of the daemon is the standard input of this command, which ssh passes on (see standardInput). A shell gives
     * a command that it starts in the background /dev/null as its standard input, so what ssh passes on is kept in the
     * descriptor 3 first and given to the daemon from there.
     *
     * The daemon is told to stop itself if no client that knows its secret connects in fmpjDaemonClaimTimeout seconds: the command that starts it
     * connects to check it, and if it cannot (a firewall, a name that resolves to another network) nothing else would stop a daemon that
     * runs on another machine.
     */
    private String getUnixRemoteCommand(int port)
    {
        return LaunchCommands.forLoginShell("exec 3<&0;"+unixDaemonCommand(port)+" --secret-stdin --claim-within "+config.daemonClaimTimeout()+" <&3 3<&- &");
    }

    /** The secret of the daemon, for the daemons that are started on Unix machines (Windows ones read it from their file). */
    @Override
    protected String standardInput(String machine)
    {
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.MAC_OS:
            case FMPJRuntimeUtil.UNIX_OS:
                return SecretStore.toText(SecretStore.loadOrCreate(config.secretFile())) + "\n";

            default:
                return null;
        }
    }

    @Override
    public boolean failed(int daemon, String[] error)
    {
        return new ProcessExit().failed(processes[daemon], false, daemon, error);
    }

    @Override
    public String toString()
    {
        return "SSH";
    }

    @Override
    public boolean isAvailable()
    {
        if(available == null)
            available = checkSSH();

        return available;
    }

    private boolean checkSSH()
    {
        Process process;
        String out = "";
        int value;
        List<String> command = new ArrayList<>();

        command.add(LAUNCHER);
        command.add("-V");

        LOG.log(Level.DEBUG, () -> "Checking whether ssh is available: command=" + command);

        ProcessBuilder pb = new ProcessBuilder(command);
        pb = pb.redirectErrorStream(true);

        try
        {
            process = pb.start();
            value = process.waitFor();

            String line = "";
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));

            // Every line is kept: the last one used to be lost, and it is the one with the reason
            while((line = reader.readLine()) != null)
            {
                if(!line.isEmpty())
                    out += (out.isEmpty() ? "" : " ") + line;
            }
        }
        catch (IOException ioe)
        {
            throw new FMPJRuntimeException(ioe);
        }
        catch (InterruptedException ie)
        {
            throw new FMPJRuntimeException(ie);
        }

        if(value != 0)
        {
            this.notAvailable = "SSH was selected but it seems that is not available -> "+out;

            if(LOG.isLoggable(Level.DEBUG))
                LOG.log(Level.DEBUG, "ssh is not available: command=" + command + ", exitCode=" + value + ", output=" + out);

            return false;
        }

        launcherCommand = LAUNCHER;

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "ssh is available: launcher=" + launcherCommand + ", version=" + out);

        return true;
    }
}
