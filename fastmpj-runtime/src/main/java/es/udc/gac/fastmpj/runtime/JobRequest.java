package es.udc.gac.fastmpj.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.jar.Manifest;

import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationFillupStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationRoundRobinStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationStrategy;
import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;

/**
 * What the command line of {@code fmpjrun} and {@code fmpjexec} asks for: the job and how to place it. Where the job
 * can run, which depends on the machine and the job scheduler, is decided later by the {@link JobRunner}.
 */
final class JobRequest
{
    private final JobSpec spec;
    private final boolean nprocsGiven;
    private final String hostfile;
    private final int port;
    private final int npernode;
    private final boolean displayMap;
    private final FMPJAllocationStrategy strategy;

    private JobRequest(JobSpec spec, boolean nprocsGiven, String hostfile, int port, int npernode, boolean displayMap, FMPJAllocationStrategy strategy)
    {
        this.spec = spec;
        this.nprocsGiven = nprocsGiven;
        this.hostfile = hostfile;
        this.port = port;
        this.npernode = npernode;
        this.displayMap = displayMap;
        this.strategy = strategy;
    }

    /** @throws FMPJUsageException if the options cannot be used together or there is no application */
    static JobRequest parse(CommandLine line)
    {
        return parse(line, System::getenv);
    }

    /** @param shell the value of a variable of the shell that runs the command, null if it does not have it */
    static JobRequest parse(CommandLine line, Function<String, String> shell)
    {
        JobSpec.Builder job = JobSpec.builder();
        boolean runjar = line.has("jar"), runclass = line.has("class");
        String device = line.has("dev") ? line.value("dev") : FMPJRuntimeUtil.DEFAULT_DEVICE;

        job.jvmArgs(line.jvmArguments());
        job.appArgs(line.applicationArguments());
        job.device(device);

        if(line.has("np"))
            job.nprocs(line.integer("np", FMPJRuntimeUtil.DEFAULT_NP));

        if(line.has("dport"))
            job.devicePort(line.integer("dport", 0));

        if(line.has("psl"))
            job.psl(line.integer("psl", 0));

        if(line.has("wdir"))
            job.wdir(line.value("wdir"));

        if(line.has("display-binding"))
            job.displayBinding(true);

        if(line.has("round-robin") && line.has("fill-up"))
            throw new FMPJUsageException("-round-robin and -fill-up cannot be used together");

        FMPJAllocationStrategy strategy = line.has("round-robin") ? new FMPJAllocationRoundRobinStrategy() : new FMPJAllocationFillupStrategy();

        if(line.has("cpu-bind"))
            job.cpuBinding(line.value("cpu-bind").equals("core") ? FMPJRuntimeUtil.CPU_BINDING_CORE : FMPJRuntimeUtil.CPU_BINDING_NONE);

        // The ranks of smdev share the streams of their JVM, so their output cannot be told apart
        if(line.has("tag-output") && !device.equalsIgnoreCase("smdev"))
            job.tagOutput(true);

        Map<String, String> env = new HashMap<>();

        for(String variable : line.values("env"))
        {
            // The value is everything after the first '=': it may contain others or be empty
            int equals = variable.indexOf('=');

            if(equals >= 0)
                env.put(variable.substring(0, equals), variable.substring(equals+1));
            else
            {
                String value = shell.apply(variable);

                if(value == null)
                    throw new FMPJUsageException("-env " + variable + ": the variable is not set in this shell, give it a value with -env "
                            + variable + "=value");

                env.put(variable, value);
            }
        }

        job.env(env);

        String userCP = String.join(FMPJRuntimeUtil.OS_PATH_SEPARATOR, line.values("cp"));

        if(device.equalsIgnoreCase("mpidev"))
            throw new FMPJUsageException("It is not possible to use the FastMPJ runtime with the native MPI device ("+device+"): "
                    + "use the MPI runtime to start your MPJ parallel application (more details in the FastMPJ documentation)");

        if(runjar == false && runclass == false)
            throw new FMPJUsageException("You have to specify a class or jar file to be executed (-class or -jar)");

        if(!userCP.equals(""))
            job.userClasspath(userCP);

        if(runjar)
        {
            String jar = line.value("jar");

            /* The Class-Path of the manifest is processed by the class loaders, relative to the jar */
            Manifest manifest = FMPJRuntimeUtil.getManifestFromJarFile(jar);
            job.jarName(jar).className(FMPJRuntimeUtil.getAppNameFromManifestFile(manifest));
        }
        else
            job.className(line.value("class"));

        return new JobRequest(job.build(), line.has("np"), line.value("hostfile"), line.integer("port", DaemonServer.NO_PORT),
                line.has("npernode") ? line.integer("npernode", 0) : 0, line.has("display-map"), strategy);
    }

    /** The job; its number of processes is that of {@code -np} or the default one, see {@link #nprocsGiven()}. */
    JobSpec spec()
    {
        return spec;
    }

    /** False if the user did not say how many processes: then the machines of the job decide. */
    boolean nprocsGiven()
    {
        return nprocsGiven;
    }

    /** The hostfile of the command line, null if there was none. */
    String hostfile()
    {
        return hostfile;
    }

    /** The port of the daemons, {@link DaemonServer#NO_PORT} if the command line did not say. */
    int port()
    {
        return port;
    }

    /** The processes per node, 0 if not asked. */
    int npernode()
    {
        return npernode;
    }

    boolean displayMap()
    {
        return displayMap;
    }

    FMPJAllocationStrategy strategy()
    {
        return strategy;
    }
}
