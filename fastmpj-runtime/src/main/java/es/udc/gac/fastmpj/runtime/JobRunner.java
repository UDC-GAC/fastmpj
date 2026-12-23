package es.udc.gac.fastmpj.runtime;

import java.lang.System.Logger.Level;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.allocation.Allocation;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.launcher.Launcher;
import es.udc.gac.fastmpj.runtime.launcher.Launchers;
import es.udc.gac.fastmpj.runtime.starter.FMPJClassPath;
import es.udc.gac.fastmpj.runtime.starter.FMPJStarter;

/**
 * Runs a job, on this machine or on the daemons of the machines of a hostfile. {@code fmpjrun} and {@code fmpjexec} are
 * this with a different {@link DaemonPolicy}; each run keeps its own state.
 */
final class JobRunner
{
    /** What to do with the daemons that the job needs. */
    enum DaemonPolicy
    {
        /** {@code fmpjrun}: start the daemons that are not running and, when the job ends, stop those that it started. */
        START_AND_STOP,
        /** {@code fmpjexec}: the daemons are already running (as under a job scheduler or after {@code fmpjdboot}) and stay so. */
        USE_RUNNING
    }

    private static final System.Logger LOG = FMPJLogging.getLogger(JobRunner.class);

    static CommandSpec spec(String name, String purpose)
    {
        final String placement = "Process placement", communication = "Communication", environment = "Environment", application = "Application";

        return CommandSpec.of(name, "Jobs", purpose, "[OPTIONS] [JVM_ARGS] (-class <class> | -jar <jar>) [APP_ARGS]")
                .note("Options before -class or -jar that are not recognized are passed to the JVM; everything after it is passed to the application.")
                .option(OptionSpec.integer("np", "n", 1, placement, "Number of processes (default: " + FMPJRuntimeUtil.DEFAULT_NP + ")").abbreviation("n"))
                .option(OptionSpec.integer("npernode", "n", 1, placement, "Most processes per node (never more than its slots)"))
                .option(CommonOptions.jobHostfile(placement))
                .option(OptionSpec.flag("fill-up", placement, "Fill each node before moving to the next (default)").abbreviation("fu"))
                .option(OptionSpec.flag("round-robin", placement, "Distribute the processes cyclically across the nodes").abbreviation("rr"))
                .option(OptionSpec.choice("cpu-bind", List.of("none", "core"), placement, "Bind the processes to cores (default: none)"))
                .option(OptionSpec.flag("display-map", placement, "Print the process map before launching").abbreviation("dmap"))
                .option(OptionSpec.flag("display-binding", placement, "Print the core binding of each process").abbreviation("dbind"))
                .option(OptionSpec.string("dev", "device", communication, "Communication device (default: " + FMPJRuntimeUtil.DEFAULT_DEVICE + ")"))
                .option(OptionSpec.integer("dport", "port", 1, communication, "Initial port used by the device (default: " + FMPJRuntimeUtil.DEFAULT_DEVICE_PORT + ")").abbreviation("dp"))
                .option(OptionSpec.integer("psl", "bytes", 1, communication, "Protocol switch limit (default: " + FMPJRuntimeUtil.DEFAULT_PSL + ")"))
                .option(CommonOptions.port(communication))
                .option(OptionSpec.string("cp", "path", environment, "Class path of the application; it can be repeated").alias("classpath").repeatable())
                .option(OptionSpec.string("wdir", "dir", environment, "Working directory of the processes").abbreviation("wd"))
                .option(OptionSpec.keyValue("env", "name[=value]", environment, "Set an environment variable in the processes, without a value with the one of this shell; it can be repeated").repeatable())
                .option(OptionSpec.flag("tag-output", environment, "Prefix each line of output with the rank of its process (not for smdev)").abbreviation("to"))
                .option(OptionSpec.string("class", "class", application, "Main class of the application"))
                .option(OptionSpec.string("jar", "jar", application, "Executable jar of the application"))
                .endsWithAnyOf("class", "jar");
    }


    static final CommandSpec RUN_SPEC = spec("fmpjrun", "Launch a parallel application, starting the daemons it needs and stopping them afterwards");
    static final CommandSpec EXEC_SPEC = spec("fmpjexec", "Launch a parallel application on running daemons");

    /** Where the job can run. */
    private static final class Machines
    {
        final List<FMPJMachine> machines;
        /** The names of the machines whose daemons run the job, null if it runs on this machine. */
        final List<String> hosts;
        final JobSpec spec;
        /** The bootstrap method that found them, which starts their daemons. */
        final Launcher launcher;

        Machines(List<FMPJMachine> machines, List<String> hosts, JobSpec spec, Launcher launcher)
        {
            this.machines = machines;
            this.hosts = hosts;
            this.spec = spec;
            this.launcher = launcher;
        }

        boolean local()
        {
            return hosts == null;
        }
    }

    /**
     * Applies {@code -npernode} to the machines: a node runs at most that many processes, and never more than its slots (as Open MPI
     * does with {@code --map-by ppr:N:node}, where a node of 4 slots gets 4 processes whatever N is). The slots of each machine are
     * lowered to that number.
     *
     * @return the processes that all the machines can run
     */
    static int capacity(List<FMPJMachine> machines, int npernode)
    {
        int total = 0;

        for(FMPJMachine machine: machines)
        {
            machine.setSlots(Math.min(machine.getSlots(), npernode));
            total += machine.getSlots();
        }

        return total;
    }

    /** The processes of a job whose {@code -np} was not given. {@code machines} already have the slots that {@link #capacity} left them. */
    static int defaultProcesses(boolean scheduler, boolean smdev, int npernode, List<FMPJMachine> machines, int schedulerProcesses)
    {
        if(scheduler)
        {
            if(smdev)
                return machines.get(0).getSlots();

            return npernode > 0 ? slots(machines) : schedulerProcesses;
        }

        return npernode > 0 ? slots(machines) : machines.size();
    }

    private static int slots(List<FMPJMachine> machines)
    {
        int total = 0;

        for(FMPJMachine machine: machines)
            total += machine.getSlots();

        return total;
    }

    /** A job cannot have more processes than the machines can run with {@code -npernode}; fewer is fine, the first machines are filled. */
    static void requireCapacity(int nodes, int capacity, int nprocs, int npernode)
    {
        if(nprocs > capacity)
            throw new FMPJRuntimeException("There are not enough slots ("+capacity+" on "+nodes+" nodes) to satisfy your request " +
                    "to launch "+nprocs+" processes on a "+npernode+" process-per-node basis: a node runs no more processes than its slots.");
    }

    /** A job that runs on this machine alone has no nodes to apply {@code -npernode} to. */
    static void warnIfNpernodeIsIgnored(boolean local, int npernode, java.io.PrintStream err)
    {
        if(local && npernode > 0)
            err.println("FastMPJ: warning: -npernode is ignored: the job runs on this machine only");
    }

    private final DaemonPolicy policy;

    JobRunner(DaemonPolicy policy)
    {
        this.policy = policy;
    }

    /** The command {@code fmpjrun}. */
    static int run(CommandLine line)
    {
        return new JobRunner(DaemonPolicy.START_AND_STOP).execute(line);
    }

    /** The command {@code fmpjexec}. */
    static int exec(CommandLine line)
    {
        return new JobRunner(DaemonPolicy.USE_RUNNING).execute(line);
    }

    int execute(CommandLine line)
    {
        JobRequest request = JobRequest.parse(line);

        FMPJClassPath.requireDevice(FMPJConfig.get().libDir(), request.spec().device());

        Machines where = machines(request);
        Allocation allocation = allocate(request, where);
        int port = request.port() == DaemonServer.NO_PORT ? FMPJConfig.get().daemonPort() : request.port();
        List<String> started = List.of();

        if(policy == DaemonPolicy.START_AND_STOP && !where.local())
            started = startDaemons(where.launcher, daemonHosts(allocation), port);

        int exitCode;

        try
        {
            exitCode = runJob(request, where, allocation, port, started);
        }
        catch(Throwable t)
        {
            LOG.log(Level.ERROR, "The job failed", t);
            stopDaemons(started, port);
            throw t instanceof FMPJRuntimeException ? (FMPJRuntimeException) t : new FMPJRuntimeException(t);
        }

        stopDaemons(started, port);
        return exitCode;
    }

    /** Which processes each machine runs. It is decided before the daemons are started, because only the machines that run some need one. */
    private static Allocation allocate(JobRequest request, Machines where)
    {
        JobSpec spec = where.spec;

        if(!where.local() && request.npernode() > 0)
            requireCapacity(where.hosts.size(), slots(where.machines), spec.nprocs(), request.npernode());

        return request.strategy().allocate(spec.nprocs(), spec.starter() == FMPJStarter.MULTICORE ? where.machines.subList(0, 1) : where.machines);
    }

    /** The machines that need a daemon, in the order of the host file or of the allocation of the scheduler. */
    static List<String> daemonHosts(Allocation allocation)
    {
        return allocation.usedNodes().stream().map(Allocation.Node::name).collect(Collectors.toList());
    }

    /** @return the machines where a daemon had to be started, which are the only ones to stop afterwards */
    private static List<String> startDaemons(Launcher launcher, List<String> hosts, int port)
    {
        // With the detailed log, the progress of the daemons is also shown on the console
        boolean detailed = LOG.isLoggable(Level.DEBUG);
        FMPJAllExit.DETAILED_OUTPUT = detailed;

        int daemonsToStart = hosts.size();
        FMPJBoot.Result boot = FMPJBoot.bootDaemons(launcher, hosts, port, daemonsToStart, detailed);

        if(boot.running() != daemonsToStart)
        {
            LOG.log(Level.ERROR, () -> "The job cannot run because some daemons did not start: running=" + boot.running() + ", needed=" + daemonsToStart
                    + ", started=" + boot.started() + ", boot output=" + boot.output().trim());
            stopDaemons(boot.started(), port);
            throw new FMPJRuntimeException("It is not possible to run the application because there was a problem starting the daemons:\n"
                    + boot.output().trim());
        }

        return boot.started();
    }

    private static void stopDaemons(List<String> started, int port)
    {
        if(!started.isEmpty())
            FMPJAllExit.stopDaemons(started, port, started.size());
    }

    private static Machines machines(JobRequest request)
    {
        JobSpec spec = request.spec();
        List<String> hosts = null;
        List<FMPJMachine> machines = null;
        boolean local = false;
        Launcher launcher = Launchers.select(FMPJConfig.get(), System.getenv());
        boolean scheduler = launcher.isScheduler();
        boolean smdev = spec.device().equals("smdev");
        /* The slots of a machine that is not given them: -npernode, else one */
        int defaultSlots = request.npernode() > 0 ? request.npernode() : 1;
        int schedulerProcesses = 0;

        if(scheduler)
        {
            launcher.warnIfHostfileIsIgnored(request.hostfile());
            Launcher.Nodes nodes = launcher.discover(request.hostfile(), defaultSlots);
            machines = nodes.machines();
            schedulerProcesses = nodes.nprocs();

            if(smdev)
                local = true;
            else
                hosts = nodes.hostnames();
        }
        else
        {
            /* device != smdev && machineFile is specified */
            if(!smdev && request.hostfile() != null)
            {
                Launcher.Nodes nodes = launcher.discover(request.hostfile(), defaultSlots);
                machines = nodes.machines();
                hosts = nodes.hostnames();
            }
            else
                local = true;
        }

        /* No job scheduler or no machines file && running in localhost */
        if(local && machines == null)
        {
            try
            {
                String hostname = InetAddress.getLocalHost().getHostName();
                machines = new ArrayList<>();
                machines.add(new FMPJMachine(hostname,defaultSlots));
            }
            catch (UnknownHostException ue)
            {
                throw new FMPJRuntimeException(ue);
            }
        }

        warnIfNpernodeIsIgnored(local, request.npernode(), System.err);

        if(!local && request.npernode() > 0)
            capacity(machines, request.npernode());

        /* The user has not specified -np|-n parameter */
        if(!request.nprocsGiven())
            spec = spec.withNprocs(defaultProcesses(scheduler, smdev, request.npernode(), machines, schedulerProcesses));

        final JobSpec job = spec;
        final List<FMPJMachine> found = machines;
        LOG.log(Level.DEBUG, () -> "Machines of the job: processes=" + job.nprocs() + ", machines="
                + found.stream().map(m -> m.getName() + " (slots=" + m.getSlots() + ")").collect(Collectors.joining(", ")));

        return new Machines(machines, hosts, spec, launcher);
    }

    /** @return the exit code of the job: that of the first rank that failed, 0 if none did */
    private int runJob(JobRequest request, Machines where, Allocation allocation, int port, List<String> started) throws Exception
    {
        JobSpec spec = where.spec;

        /* Printing the FastMPJ configuration header */
        FMPJRuntimeUtil.printHeader(spec);

        if(request.displayMap())
            FMPJRuntimeUtil.printJobMap(allocation);

        LOG.log(Level.DEBUG, () -> "Job map: " + allocation.usedNodes().stream()
                .map(n -> n.name() + " ranks=" + Arrays.toString(n.ranks())).collect(Collectors.joining("; ")));
        LOG.log(Level.DEBUG, () -> "Job parameters: " + spec);

        LOG.log(Level.INFO, () -> "Job started: processes=" + spec.nprocs() + ", device=" + spec.device()
                + ", where=" + (where.local() ? "local machine" : "daemons") + ", daemonPolicy=" + policy);

        int exitCode;

        if(where.local())
            exitCode = runInThisMachine(spec, allocation);
        else
            exitCode = runInDaemons(spec, allocation, port, started);

        LOG.log(Level.INFO, () -> "Job finished: exitCode=" + exitCode);
        return exitCode;
    }

    private static int runInThisMachine(JobSpec spec, Allocation allocation)
    {
        Allocation.Node node = allocation.nodes().get(0);
        int[] ranks = node.ranks();
        FMPJStarter starter = FMPJStarter.create(spec, ranks, allocation.hosts(), FMPJConfig.get());

        /* Starting processes */
        List<Process> processes = starter.run();

        /* What the starter has to tell the user: here the user is at the other end of this process */
        starter.notices().forEach(System.err::println);

        /* Starting output reception from localhost */
        return FMPJIOUtil.getLocalHostOutput(ProcessSupervisor.Watched.of(spec, ranks, processes), node.name(), spec.tagOutput());
    }

    private static int runInDaemons(JobSpec spec, Allocation allocation, int port, List<String> started) throws Exception
    {
        /* A secret that cannot be used ends the command here, before anything is started */
        DaemonJob job = new DaemonJob(new DaemonConnector(FMPJConfig.get()), port, FMPJConfig.get().maxParallel(), spec, allocation, System.out, System.err);
        FMPJShutDownThread hook = new FMPJShutDownThread(job, port, started);
        Runtime.getRuntime().addShutdownHook(hook);

        try
        {
            return job.run();
        }
        finally
        {
            releaseHook(hook);
        }
    }

    /** Takes the thread out of the shutdown hooks, unless it is already running because the client was told to stop: then it is waited for. */
    private static void releaseHook(FMPJShutDownThread hook) throws InterruptedException
    {
        if(!hook.hasStarted())
        {
            try
            {
                Runtime.getRuntime().removeShutdownHook(hook);
                return;
            }
            catch(IllegalStateException e)
            {
                // The shutdown began after the check
            }
        }

        hook.join();
    }
}
