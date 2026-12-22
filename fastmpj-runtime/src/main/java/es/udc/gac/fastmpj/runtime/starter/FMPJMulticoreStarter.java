package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.lang.System.Logger.Level;
import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.StringTokenizer;

import es.udc.gac.fastmpj.runtime.FMPJ;
import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;


public class FMPJMulticoreStarter extends FMPJStarter
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJMulticoreStarter.class);

    private static int nthreads;
    private static int initialRank;
    private static String deviceName;
    private static String className;
    private static URL[] unsharedClasspath;
    private static String userClassPath;
    private static String cpuBinding;
    private static boolean displayBinding;

    public FMPJMulticoreStarter(JobSpec spec, int[] ranks, List<String> hosts, FMPJConfig config)
    {
        super(spec, ranks, hosts, config);
    }

    @Override
    public List<Process> run() throws FMPJRuntimeException
    {
        List<Process> processes = new ArrayList<>();
        String cpuBind = null;

        LOG.log(Level.INFO, () -> "Starting one JVM that runs the ranks as threads: threads=" + spec.nprocs() + ", initialRank=" + ranks[0]);

        if(bindingRequested())
        {
            /* Setting process CPU binding policy */
            cpuBind = FMPJRuntimeUtil.CPUBindingToString(spec.cpuBinding());

            if(spec.displayBinding())
                cpuBind = cpuBind + ":true";
        }

        /* Launch new JVM, whose first rank is the initial rank of its threads */
        processes.add(FMPJStarter.launchJVM(builder.command(ranks[0], null, null, cpuBind), spec.wdir(), builder.environment()));

        return processes;
    }

    @Override
    public String toString()
    {
        return "MULTICORE";
    }

    public static void main(String args[])
    {
        FMPJ.runMain("FMPJMulticoreStarter", () -> run(args));
    }

    private static void run(String args[])
    {
        if (args.length == 0)
            throw new FMPJRuntimeException ("java [JVM_ARGS] es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter JAVA_APP [APP_ARGS]");

        FMPJMulticoreStarter.processInput(args);
        FMPJMulticoreStarter.unsharedClasspath =  FMPJMulticoreStarter.getUnSharedClassPath();
        Thread[] threads = new FMPJThread[FMPJMulticoreStarter.nthreads];
        String[] AppArgs = new String[args.length-1];

        if(AppArgs.length>0)
            System.arraycopy(args, 1, AppArgs, 0, AppArgs.length);

        LOG.log(Level.INFO, () -> "Starting the rank threads: threads=" + FMPJMulticoreStarter.nthreads + ", initialRank=" + FMPJMulticoreStarter.initialRank
                + ", device=" + FMPJMulticoreStarter.deviceName + ", class=" + FMPJMulticoreStarter.className);
        LOG.log(Level.DEBUG, () -> "Settings of the rank threads: appArgs=" + Arrays.toString(AppArgs) + ", userClassPath=" + FMPJMulticoreStarter.userClassPath
                + ", cpuBinding=" + FMPJMulticoreStarter.cpuBinding + ", displayBinding=" + FMPJMulticoreStarter.displayBinding);
        LOG.log(Level.DEBUG, () -> "Class paths: shared=" + System.getProperty("java.class.path") + ", unshared=" + Arrays.toString(FMPJMulticoreStarter.unsharedClasspath));

        // Make the properties thread local from here
        System.setProperties(new FMPJThreadProperties(System.getProperties()));

        String[] binding = null;
        String path_topologyfile = null;
        int cpuBindingInt = FMPJRuntimeUtil.CPUBindingToInt(FMPJMulticoreStarter.cpuBinding);

        if(cpuBindingInt != FMPJRuntimeUtil.CPU_BINDING_NONE || FMPJMulticoreStarter.displayBinding)
        {
            /* Getting CPU binding for each thread */
            binding = FMPJStarter.getCPUBinding(cpuBindingInt, FMPJMulticoreStarter.displayBinding, FMPJMulticoreStarter.nthreads);
            /* Getting local HWLOC topology file */
            path_topologyfile = FMPJStarter.getTopologyFile();
        }

        int rank = FMPJMulticoreStarter.initialRank;

        /* Creating FMPJ threads */
        for(int i=0; i<FMPJMulticoreStarter.nthreads; i++)
        {
            if(binding == null)
                threads[i] = new FMPJThread(rank, null, path_topologyfile, FMPJMulticoreStarter.unsharedClasspath, FMPJMulticoreStarter.className, AppArgs);
            else
                threads[i] = new FMPJThread(rank, binding[i], path_topologyfile, FMPJMulticoreStarter.unsharedClasspath, FMPJMulticoreStarter.className, AppArgs);

            threads[i].setName(Integer.toString(rank));
            threads[i].setUncaughtExceptionHandler(FMPJMulticoreStarter::haltOnUncaughtException);
            rank++;
        }

        /* Starting FMPJ threads */
        for(int i=0; i<FMPJMulticoreStarter.nthreads; i++)
            threads[i].start();

        try
        {
            for(int i=0; i<FMPJMulticoreStarter.nthreads; i++)
                threads[i].join();
        }
        catch(InterruptedException e)
        {
            LOG.log(Level.ERROR, "Interrupted while waiting for the rank threads to finish", e);
            throw new FMPJRuntimeException(e);
        }

        LOG.log(Level.INFO, () -> "All the rank threads finished: threads=" + FMPJMulticoreStarter.nthreads);
    }

    /**
     * A rank that dies leaves the others waiting for it, and the JVM does not end while a thread runs: the whole JVM
     * has to end, as the JVM of a rank of any other device does. {@code halt} and not {@code exit}: a shutdown
     * hook could wait for the threads that are stuck.
     */
    /* What java shows for a main method that throws is the exception of the application, not the ones that FMPJThread wraps it in. */
    static Throwable shownException(Throwable error)
    {
        if(error instanceof FMPJRuntimeException && error.getCause() instanceof InvocationTargetException && error.getCause().getCause() != null)
            return error.getCause().getCause();

        return error;
    }

    private static void haltOnUncaughtException(Thread thread, Throwable error)
    {
        System.err.print("Exception in thread \"" + thread.getName() + "\" ");
        shownException(error).printStackTrace();
        System.err.println("Rank " + thread.getName() + " ended with an uncaught exception: the JVM that runs the ranks is halted with exit code 1");
        System.out.flush();
        System.err.flush();
        LOG.log(Level.ERROR, () -> "A rank thread ended with an uncaught exception: rank=" + thread.getName() + ", the JVM is halted", error);
        Runtime.getRuntime().halt(1);
    }

    private static void processInput(String[] args) throws FMPJRuntimeException
    {
        FMPJMulticoreStarter.className = args[0];
        FMPJMulticoreStarter.initialRank = FMPJMulticoreStarter.getRank();
        FMPJMulticoreStarter.nthreads = FMPJMulticoreStarter.getNprocs();
        FMPJMulticoreStarter.deviceName = FMPJMulticoreStarter.getDeviceName();
        FMPJMulticoreStarter.userClassPath = FMPJMulticoreStarter.getUserClasspath();
        FMPJMulticoreStarter.cpuBinding =  FMPJMulticoreStarter.getCPUBinding();
    }

    private static URL[] getUnSharedClassPath() throws FMPJRuntimeException
    {
        List<URL> cp = new ArrayList<>();

        try
        {
            /* FMPJ unshared classpath */
            String unSharedClassPath = FMPJClassPath.unshared(FMPJConfig.get().libDir(), FMPJMulticoreStarter.deviceName, System.getProperty("user.dir"));
            StringTokenizer tokens = new StringTokenizer(unSharedClassPath, FMPJRuntimeUtil.OS_PATH_SEPARATOR);

            while(tokens.hasMoreTokens())
                cp.add(new File(tokens.nextToken()).toURI().toURL());

            /* User defined classpath */
            if(FMPJMulticoreStarter.userClassPath != null)
            {
                tokens = new StringTokenizer(FMPJMulticoreStarter.userClassPath, FMPJRuntimeUtil.OS_PATH_SEPARATOR);

                while(tokens.hasMoreTokens())
                    cp.add(new File(tokens.nextToken()).toURI().toURL());
            }
        }
        catch(MalformedURLException e)
        {
            LOG.log(Level.ERROR, "Invalid entry in the class path of the ranks", e);
            throw new FMPJRuntimeException(e);
        }
        return cp.toArray(new URL[0]);
    }

    private static int getRank()
    {
        String rank = System.getProperty("mpj.rank");

        if(rank == null)
            throw new FMPJRuntimeException("es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter initialization failed (#1)");

        return Integer.parseInt(rank);
    }

    private static int getNprocs()
    {
        String value = System.getProperty("mpj.nprocs");

        if(value == null)
            throw new FMPJRuntimeException("es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter initialization failed (#2)");

        return Integer.parseInt(value);
    }

    private static String getDeviceName()
    {
        String dev = System.getProperty("xxdev.dev");

        if(dev == null)
            throw new FMPJRuntimeException("es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter initialization failed (#3)");

        return dev;
    }

    private static String getUserClasspath()
    {
        String value = System.getProperty("user.classpath");

        if(value == null)
            throw new FMPJRuntimeException("es.udc.gac.fastmpj.runtime.starter.FMPJMulticoreStarter initialization failed (#4)");

        return value;
    }

    private static String getCPUBinding()
    {
        displayBinding = false;

        String value = System.getProperty("cpu.bind");

        if(value == null)
            return "none";

        String tokens[] = value.split(":");

        if(tokens.length != 2)
            return value;

        if(tokens[1].equalsIgnoreCase("true"))
            displayBinding = true;

        return tokens[0];
    }
}
