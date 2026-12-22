package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJ;
import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.FMPJUsageException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

public abstract class Launcher
{
    private static final System.Logger LOG = FMPJLogging.getLogger(Launcher.class);

    /**
     * Where a job can run, as a launcher finds it: the machines with their slots and the number of processes that the job has, if a
     * scheduler says it. The launcher does not keep it, so finding the nodes and starting the daemons on them are two things.
     */
    public static final class Nodes
    {
        private final List<FMPJMachine> machines;
        private final int nprocs;

        Nodes(List<FMPJMachine> machines, int nprocs)
        {
            this.machines = machines;
            this.nprocs = nprocs;
        }

        public List<FMPJMachine> machines()
        {
            return machines;
        }

        /** The processes of the job when a scheduler allocated them; for a hostfile, the default number of processes. */
        public int nprocs()
        {
            return nprocs;
        }

        public List<String> hostnames()
        {
            List<String> hostnames = new ArrayList<>();

            for(FMPJMachine machine: machines)
                hostnames.add(machine.getName());

            return hostnames;
        }
    }

    protected final FMPJConfig config;
    /** The environment of the process, as the caller gave it. */
    protected final Map<String, String> variables;
    /** What the remote command sets before the daemon: FMPJ_HOME, JAVA_HOME and DISPLAY. */
    final String environment;

    protected Process[] processes = null;
    protected String notAvailable = null;
    protected String application = null;
    protected String arguments = null;
    protected String jvm_args = null;
    protected String java_classpath = null;
    protected String java_class = null;

    /**
     * @param config the configuration of the installation
     * @param variables the environment of the process: where the scheduler variables and DISPLAY are read from
     */
    Launcher(FMPJConfig config, Map<String, String> variables)
    {
        this.config = config;
        this.variables = variables;
        this.environment = remoteEnvironment();

        /*
         * $JAVA_HOME/bin/java
         * 			JVM_OPTS
         * 			-Djava.library.path=$FMPJ_HOME/lib
         * 			-cp $FMPJ_HOME/lib/mpj.jar:$FMPJ_HOME/lib/runtime.jar:$FMPJ_HOME/lib/jhwloc.jar
         * 			es.udc.gac.fastmpj.runtime.FMPJ daemon
         *
         * application = $JAVA_HOME/bin/java
         * jvm_args = -Djava.library.path=$FMPJ_HOME/lib + Any JVM option specified by "fmpjDaemonJvmOpts" in conf/runtime.properties (e.g., -Xms64M -Xmx512M)
         * java_classpath = -cp $FMPJ_HOME/lib/mpj.jar:$FMPJ_HOME/lib/runtime.jar:$FMPJ_HOME/lib/jhwloc.jar
         * java_class = es.udc.gac.fastmpj.runtime.FMPJ daemon
         * arguments = jvm_args + java_classpath + java_class
         */
        this.application = config.javaCommand();
        this.jvm_args = "-Djava.library.path="+config.libDir()+" "+config.daemonJvmOpts();
        this.java_classpath = "-cp "+getDaemonClasspath();
        this.java_class = FMPJ.class.getCanonicalName()+" daemon";
        this.arguments = this.jvm_args+" "+this.java_classpath+" "+this.java_class;

        this.notAvailable = "";
    }

    String getDaemonClasspath()
    {
        return config.libDir()+"mpj.jar"+
                FMPJRuntimeUtil.OS_PATH_SEPARATOR+config.libDir()+"runtime.jar"+
                FMPJRuntimeUtil.OS_PATH_SEPARATOR+config.libDir()+"jhwloc.jar";
    }

    /* The daemon for the shell of a Unix machine. It mirrors "arguments", which cannot be quoted because the launchers that do not
     * use a shell (SLURM, TM) split it by spaces. */
    String unixDaemonCommand(int port)
    {
        return LaunchCommands.unixDaemonCommand(config.fmpjHome(), config.javaHome(), variables.get("DISPLAY"), application,
                config.libDir(), config.daemonJvmOpts(), getDaemonClasspath(), java_class, port);
    }

    /**
     * Where a job can run.
     *
     * @param machineFile  the hostfile; the launchers of a scheduler ignore it
     * @param defaultSlots the slots of a machine that the hostfile does not give them to
     */
    public abstract Nodes discover(String machineFile, int defaultSlots);

    /**
     * The nodes for a command that works on the daemons of several machines: a job scheduler gives them, and with any other launcher the
     * user has to say which they are with a hostfile (there is no default one, so that no file is read by surprise).
     *
     * @throws FMPJUsageException there is no hostfile and the launcher needs one
     */
    public final Nodes nodes(String hostfile, int defaultSlots)
    {
        if(hostfile == null && !isScheduler())
            throw new FMPJUsageException("There are no nodes to work on: give the file that lists them with -hostfile");

        warnIfHostfileIsIgnored(hostfile);

        return discover(hostfile, defaultSlots);
    }

    /** A hostfile has no effect under a job scheduler, which gives the nodes and their slots: the user is told instead of left to think that it counts. */
    public final void warnIfHostfileIsIgnored(String hostfile)
    {
        if(hostfile != null && isScheduler())
            System.err.println("FastMPJ: warning: -hostfile " + hostfile + " is ignored: under " + this + " the nodes and their slots are those of the allocation");
    }

    /** The launchers of a job scheduler get the machines from it; the rest read a hostfile. */
    public boolean isScheduler()
    {
        return false;
    }

    /** False if the daemons are not started by FastMPJ but by the user beforehand. */
    public boolean startsDaemons()
    {
        return true;
    }

    /** The machines of a hostfile, with the slots of the ones that do not give them. */
    final Nodes fromHostfile(String machineFile, int defaultSlots)
    {
        return new Nodes(HostFiles.readMachineFile(machineFile, defaultSlots), FMPJRuntimeUtil.DEFAULT_NP);
    }

    public abstract List<String> getLaunchCommand(String machine, int port);
    public abstract boolean failed(int daemon, String[] error);

    /** Where to look for the cause when a daemon does not answer and the launcher has no error to give; null if there is nothing to add. */
    public String timeoutHint()
    {
        return null;
    }
    public abstract boolean isAvailable();

    /**
     * What the launch command of the machine reads from its standard input, or null if it reads nothing. The launchers that start the
     * daemon through a channel that has one use it for the secret of the daemon, so that it is not in a command line or in the
     * environment, where other users can see it.
     */
    protected String standardInput(String machine)
    {
        return null;
    }

    public void remoteSpawn(String[] machines, int port, String[] error)
    {
        processes = new Process[machines.length];
        List<String> launchCommand = null;
        ProcessBuilder pb = null;
        int nlaunched = 0;

        for(int i=0;i<machines.length;i++)
        {
            processes[i] = null;

            if(machines[i] != null)
            {
                try
                {
                    /* Getting specific launch remote command */
                    launchCommand =  getLaunchCommand(machines[i], port);

                    if(launchCommand == null)
                    {
                        error[i] = "Fatal error in "+this.toString()+" launcher. Error code #1";
                        logLaunchFailure(machines[i], port, error[i]);
                        continue;
                    }

                    pb = new ProcessBuilder(launchCommand);
                    pb = pb.redirectErrorStream(true);

                    if(pb == null)
                    {
                        error[i] = "Fatal error in "+this.toString()+" launcher. Error code #2";
                        logLaunchFailure(machines[i], port, error[i]);
                        continue;
                    }

                    /* Starting the process on machines[i] */
                    processes[i] = pb.start();

                    /* What the command is given by its standard input, which is not where a secret can be seen by other users */
                    String input = standardInput(machines[i]);

                    if(input != null)
                    {
                        try(OutputStream stdin = processes[i].getOutputStream())
                        {
                            stdin.write(input.getBytes(StandardCharsets.US_ASCII));
                        }
                        catch(IOException e)
                        {
                            // The command has failed already: failed() reports what it printed
                            LOG.log(Level.DEBUG, () -> "The standard input of the launch command cannot be written: reason=" + e);
                        }
                    }

                    if(processes[i] == null)
                    {
                        error[i] = "Fatal error in "+this.toString()+" launcher. Error code #3";
                        logLaunchFailure(machines[i], port, error[i]);
                        continue;
                    }

                    nlaunched++;
                }
                catch (Exception e)
                {
                    processes[i] = null;
                    error[i] = e.getMessage();
                    LOG.log(Level.WARNING, "Daemon launch failed: machine=" + machines[i] + ", port=" + port + ", launcher=" + this, e);
                }
            }
        }

        final int launched = nlaunched;
        LOG.log(Level.INFO, () -> "Daemon launch finished: launched=" + launched + ", requested=" + machines.length + ", port=" + port
                + ", launcher=" + this);
    }

    private void logLaunchFailure(String machine, int port, String reason)
    {
        LOG.log(Level.WARNING, () -> "Daemon launch failed: machine=" + machine + ", port=" + port + ", launcher=" + this + ", reason=" + reason);
    }

    public void finalizeSpawn()
    {}

    public String getNotAvailableReason()
    {
        return this.notAvailable;
    }

    static String getShell()
    {
        String shell = null;

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.UNIX_OS:
            {
                shell = "bash";
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                shell = (System.getenv()).get("ComSpec");

                if(shell == null)
                    shell = "cmd.exe";

            }break;

            case FMPJRuntimeUtil.MAC_OS:
            {
                shell = "bash";
            }break;

            default:
            {
                throw new FMPJConfigException("FastMPJ Runtime does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }
        }
        /* END OS-dependant code */

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "Shell selected: " + shell);

        return shell;
    }

    private String remoteEnvironment()
    {
        /*
         * FMPJ_HOME must be always returned. If it is not defined then error.
         * JAVA_HOME must be returned only if it is defined.
         * DISPLAY must be returned only if it is defined.
         */
        String remote = null;

        LOG.log(Level.DEBUG, () -> "Operating system: name=" + System.getProperty("os.name") + ", version=" + System.getProperty("os.version"));

        /* BEGIN OS-dependant code */
        switch(FMPJRuntimeUtil.OS)
        {
            case FMPJRuntimeUtil.UNIX_OS:
            {
                remote = getUnixOSEnvironment();
            }break;

            case FMPJRuntimeUtil.WINDOWS_OS:
            {
                remote = getWindowsOSEnvironment();
            }break;

            case FMPJRuntimeUtil.MAC_OS:
            {
                remote = getUnixOSEnvironment();
            }break;

            default:
            {
                throw new FMPJConfigException("FastMPJ Runtime does not support your OS ("+FMPJRuntimeUtil.OS_NAME+").");
            }
        }
        /* END OS-dependant code */

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "Environment set in the remote commands: " + remote);

        return remote;
    }

    private String getUnixOSEnvironment()
    {
        /*
         * The shell of the remote node is assumed to understand "export NAME=value" (sh, bash, zsh...). A login shell such as
         * csh or fish would need another syntax.
         */
        String result = "export FMPJ_HOME="+config.fmpjHome();

        if(config.javaHome() != null)
            result += ";export JAVA_HOME="+config.javaHome();

        String display = variables.get("DISPLAY");

        if(display!=null)
            result += ";export DISPLAY="+display;

        return result;
    }

    private String getWindowsOSEnvironment()
    {
        /* The paths in Windows operating systems can contain whitespaces, so they must
         * be quoted. The quotes go around the whole assignment: in set VAR="value" cmd
         * keeps them as part of the value.
         */
        String result = "set \"FMPJ_HOME="+config.fmpjHome()+"\"";

        if(config.javaHome() != null)
            result += "&&set \"JAVA_HOME="+config.javaHome()+"\"";

        return result;
    }
}
