package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.io.IOException;
import java.lang.System.Logger.Level;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;


public abstract class FMPJStarter
{
    public static final int CLUSTER = 0;
    public static final int MULTICORE = 1;
    public static final String MULTICORE_CLASS_NAME = "es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter";

    static final String MPJ_RANK = "-Dmpj.rank=";
    static final String MPJ_NPROCS = "-Dmpj.nprocs=";
    static final String MPJ_HOSTFILE = "-Dmpj.hostfile=";
    static final String XXDEV_DEV = "-Dxxdev.dev=";
    static final String XXDEV_PSL = "-Dxxdev.psl=";
    static final String XXDEV_PORT = "-Dxxdev.port=";
    static final String CPU_BIND = "-Dcpu.bind=";
    static final String HWLOC_TOPO = "-Dhwloc.topology=";
    static final String USER_CLASSPATH = "-Duser.classpath=";

    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJStarter.class);

    private static String topologyFile = null;
    private static boolean bindingWarningShown = false;

    final JobSpec spec;
    final int[] ranks;
    final JvmCommandBuilder builder;
    private final List<String> hosts;
    private final List<String> notices = new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * @param ranks  the ranks that run on this machine
     * @param hosts  the machine of every rank of the job, by rank
     * @param config the installation of this machine, where the JVMs are started
     */
    FMPJStarter(JobSpec spec, int[] ranks, List<String> hosts, FMPJConfig config)
    {
        this.spec = spec;
        this.ranks = ranks.clone();
        this.hosts = List.copyOf(hosts);
        this.builder = new JvmCommandBuilder(spec, config);
        logParameters();
    }

    /** The starter that the device of the job needs, for the ranks of this machine. */
    public static FMPJStarter create(JobSpec spec, int[] ranks, List<String> hosts, FMPJConfig config)
    {
        switch(spec.starter())
        {
            case CLUSTER: return new FMPJClusterStarter(spec, ranks, hosts, config);
            case MULTICORE: return new FMPJMulticoreStarter(spec, ranks, hosts, config);
            default: throw new FMPJRuntimeException("Invalid starter <"+spec.starter()+">");
        }
    }

    public abstract List<Process> run() throws FMPJRuntimeException;

    /** Only the names of the environment variables are logged, not their values. */
    private void logParameters()
    {
        LOG.log(Level.DEBUG, () -> "Starter parameters: starter=" + (spec.starter() == CLUSTER ? "cluster" : "multicore") + ", np=" + spec.nprocs()
                + ", cpuBind=" + FMPJRuntimeUtil.CPUBindingToString(spec.cpuBinding()) + ", displayBinding=" + spec.displayBinding() + ", wdir=" + spec.wdir()
                + ", tagOutput=" + spec.tagOutput() + ", machinesFile=" + hosts + ", ranks=" + Arrays.toString(ranks)
                + ", envVars=" + builder.environment().keySet());
    }

    boolean bindingRequested()
    {
        return spec.cpuBinding() != FMPJRuntimeUtil.CPU_BINDING_NONE || spec.displayBinding();
    }

    List<String> hosts()
    {
        return hosts;
    }

    public static Process launchJVM(List<String> command, String wDir, Map<String, String> env) throws FMPJRuntimeException
    {
        // Only the names of the variables are logged: their values are not needed to find a problem and could be sensitive
        LOG.log(Level.DEBUG, () -> "Launching a process: command=" + command + ", wdir=" + wDir + ", envVars=" + (env == null ? "[]" : env.keySet()));

        Process p = null;
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(new File(wDir));
        pb.redirectErrorStream(true);
        Map<String,String> map = pb.environment();

        if(env != null && env.size()>0)
        {
            for (Map.Entry<String, String> entry : env.entrySet())
               map.put(entry.getKey(), entry.getValue());
        }

        try
        {
            p = pb.start();
        }
        catch (IOException e)
        {
            LOG.log(Level.ERROR, () -> "Cannot launch the process: command=" + command + ", wdir=" + wDir, e);
            throw new FMPJRuntimeException(e);
        }

        Process launched = p;
        LOG.log(Level.DEBUG, () -> "Process launched: pid=" + launched.pid());
        return p;
    }

    /*
     * jhwloc is optional. When CPU binding (or its display) is requested but the hwloc topology cannot be obtained, the
     * binding is ignored and the user is told.
     */
    private static String bindingIgnoredMessage(String option)
    {
        String host;

        try
        {
            host = java.net.InetAddress.getLocalHost().getHostName();
        }
        catch(java.io.IOException e)
        {
            host = "this machine";
        }

        return "WARNING: " + option + " was requested but the hwloc topology could not be obtained (are jhwloc and libhwloc available on " + host
                + " to the process that starts the ranks? see docs/native-build.md). CPU binding is ignored";
    }

    /* Where the warning goes when the starter runs in the shell of the user: standard error, once per process. */
    private static synchronized void warnBindingIgnored(String message)
    {
        if(bindingWarningShown)
            return;

        bindingWarningShown = true;
        System.err.println(message);
    }

    /**
     * What the starter has to tell the user about the job, which a daemon cannot print to the user: it sends it with the output of
     * the ranks. It is per starter, that is, per job, because a daemon serves many jobs; only the first one is kept, as the
     * options that fail for the same reason would otherwise repeat it.
     */
    public List<String> notices()
    {
        return List.copyOf(notices);
    }

    protected final void addNotice(String message)
    {
        if(notices.isEmpty())
            notices.add(message);
    }

    protected static String[] getCPUBinding(int cpuBinding, boolean displayBinding, int nranks)
    {
        return getCPUBinding(cpuBinding, displayBinding, nranks, FMPJStarter::warnBindingIgnored);
    }

    protected static String[] getCPUBinding(int cpuBinding, boolean displayBinding, int nranks, java.util.function.Consumer<String> warning)
    {
        String[] binding = null;

        switch(cpuBinding)
        {
            case FMPJRuntimeUtil.CPU_BINDING_NONE:
            {
                binding = FMPJStarter.getNoCPUBinding(nranks, displayBinding, warning);
            }break;
            case FMPJRuntimeUtil.CPU_BINDING_CORE:
            {
                binding = FMPJStarter.getCPUBindingByCore(nranks, displayBinding);

                if(binding == null)
                {
                    LOG.log(Level.WARNING, () -> "CPU binding by core is not possible (the hwloc topology is not available), so the processes run without binding: ranks=" + nranks);
                    warning.accept(bindingIgnoredMessage("CPU binding by core"));
                    binding = FMPJStarter.getNoCPUBinding(nranks, displayBinding, warning);
                }
            }break;
            default:
            {
                binding = FMPJStarter.getNoCPUBinding(nranks, displayBinding, warning);
            }
        }

        if(LOG.isLoggable(Level.DEBUG))
            LOG.log(Level.DEBUG, "CPU binding computed: policy=" + FMPJRuntimeUtil.CPUBindingToString(cpuBinding) + ", displayBinding=" + displayBinding
                    + ", ranks=" + nranks + ", binding=" + Arrays.toString(binding));

        return binding;
    }

    protected static String getTopologyFile()
    {
        return topologyFile;
    }

    private static String[] getNoCPUBinding(int nranks, boolean displayBinding, java.util.function.Consumer<String> warning)
    {
        String value = null;
        String[] binding = new String[nranks];

        if(displayBinding)
        {
            int rc = JHwlocUtil.init();

            if(rc != 0)
            {
                LOG.log(Level.WARNING, "The binding cannot be displayed because the hwloc topology is not available");
                warning.accept(bindingIgnoredMessage("-display-binding"));
                value = "none";
            }
            else
            {
                topologyFile = JHwlocUtil.getTopologyFile();
                JHwlocUtil.destroy();
                value = "none:true";
            }
        }
        else
            value = "none";

        for(int i = 0;i<nranks;i++)
            binding[i] = value;

        return binding;
    }

    private static String[] getCPUBindingByCore(int nranks, boolean displayBinding)
    {
        int rc = JHwlocUtil.init();

        if(rc != 0)
            return null;

        int ncores = JHwlocUtil.getNumberOfCores();

        if(ncores <= 0)
        {
            LOG.log(Level.WARNING, () -> "hwloc found no cores: cores=" + ncores);
            JHwlocUtil.destroy();
            return null;
        }

        String[] binding = new String[nranks];

        for(int i = 0;i<nranks;i++)
        {
            if(!displayBinding)
                binding[i] = "core:"+i%ncores;
            else
                binding[i] = "core:"+i%ncores+":true";
        }

        topologyFile = JHwlocUtil.getTopologyFile();

        if(topologyFile == null)
        {
            JHwlocUtil.destroy();
            return null;
        }

        JHwlocUtil.destroy();

        return binding;
    }
}
