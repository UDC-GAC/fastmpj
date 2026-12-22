package es.udc.gac.fastmpj.runtime.starter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntSupplier;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;
import es.udc.gac.fastmpj.runtime.RankLogConfig;

/**
 * The command that starts a JVM of a job, and its environment, in the installation of the machine where it runs: the
 * client builds it for the processes it starts itself and each daemon for those of its machine, with its own
 * {@code JAVA_HOME} and {@code FMPJ_HOME}.
 *
 * <pre>
 * cluster:   JAVA -Dproperties [JVM_ARGS] -cp CLASSPATH APP_CLASS [APP_ARGS]
 * multicore: JAVA -Dproperties [JVM_ARGS] -cp CLASSPATH FMPJStarter.MULTICORE_CLASS_NAME APP_CLASS [APP_ARGS]
 * </pre>
 *
 * With the cluster starter every rank has its own JVM, so the rank, the hostfile and the binding are those of the rank.
 * With the multicore starter the rank is the first of the threads and the starter gives each thread its own binding.
 */
public final class JvmCommandBuilder
{
    /** What {@code hwloc.topology} is when the binding is on and there is no topology file, which then is not read. */
    private static final String NO_TOPOLOGY_FILE = "file.xml";

    /** From this version on, loading a native library (ibvdev, mpidev, the binding of the cores) without the option below prints a warning. */
    private static final int NATIVE_ACCESS_WARNS_FROM = 24;
    private static final String LOG_CONFIG_CLASS = "-Djava.util.logging.config.class=" + RankLogConfig.class.getName();
    private static final String ENABLE_NATIVE_ACCESS = "--enable-native-access=ALL-UNNAMED";

    private final JobSpec spec;
    private final FMPJConfig config;
    /** The major version of the JVM that the command starts; read from its JDK the first time that it is needed and not once per rank. */
    private Integer javaMajor;
    private final IntSupplier javaMajorSource;

    /** @param config the installation where the JVMs are started */
    public JvmCommandBuilder(JobSpec spec, FMPJConfig config)
    {
        this(spec, config, () -> JavaVersion.major(config.javaCommand()));
    }

    /** @param javaMajorSource the major version of the JVM that the command starts, -1 if it is not known: the tests do not depend on the Java of the machine that runs them */
    JvmCommandBuilder(JobSpec spec, FMPJConfig config, IntSupplier javaMajorSource)
    {
        this.spec = Objects.requireNonNull(spec);
        this.config = Objects.requireNonNull(config);
        this.javaMajorSource = Objects.requireNonNull(javaMajorSource);
    }

    /**
     * @param rank         the rank, or the first of the threads of the JVM
     * @param hostfile     the file that tells the device the machine of every rank; only the cluster starter uses it
     * @param topologyFile the hwloc topology file, null if there is none
     * @param cpuBind      the binding of the rank (with {@code :true} to display it), null for the policy of the job
     */
    public List<String> command(int rank, String hostfile, String topologyFile, String cpuBind)
    {
        boolean cluster = spec.starter() == FMPJStarter.CLUSTER;
        List<String> command = new ArrayList<>();

        command.add(config.javaCommand());

        command.add(FMPJStarter.MPJ_RANK + rank);
        command.add(FMPJStarter.MPJ_NPROCS + spec.nprocs());
        command.add(FMPJStarter.XXDEV_DEV + spec.device());
        command.add(FMPJStarter.XXDEV_PSL + spec.psl());

        if(cluster)
        {
            command.add(FMPJStarter.XXDEV_PORT + spec.devicePort());
            command.add(FMPJStarter.MPJ_HOSTFILE + Objects.requireNonNull(hostfile, "the cluster starter needs a hostfile"));
        }
        else
            command.add(FMPJStarter.USER_CLASSPATH + threadsClasspath());

        if(spec.cpuBinding() != FMPJRuntimeUtil.CPU_BINDING_NONE || spec.displayBinding())
        {
            command.add(FMPJStarter.HWLOC_TOPO + (topologyFile == null ? NO_TOPOLOGY_FILE : topologyFile));
            command.add(FMPJStarter.CPU_BIND + (cpuBind == null ? FMPJRuntimeUtil.CPUBindingToString(spec.cpuBinding()) : cpuBind));
        }

        command.add(FMPJRuntimeUtil.JAVA_LIBRARY_PATH + config.libDir()
                + (config.libDir().equals(config.ibvxLibDir()) ? "" : FMPJRuntimeUtil.OS_PATH_SEPARATOR + config.ibvxLibDir()));

        // The ranks find their configuration in the same installation, even if FMPJ_HOME is not in their environment
        command.add("-D" + FMPJConfig.HOME_PROPERTY + "=" + config.fmpjHome());

        // The log of the ranks goes where the user asked for the log of the job (the option of the user is later and wins)
        String logDirectory = System.getProperty(FMPJConfig.LOG_DIR_PROPERTY);

        if(logDirectory != null && !logDirectory.isBlank())
            command.add("-D" + FMPJConfig.LOG_DIR_PROPERTY + "=" + logDirectory);

        // The core logs with System.Logger and does not know the runtime: this class gives it the level and the file (the option of the user goes later and wins)
        command.add(LOG_CONFIG_CLASS);

        // A JVM that does not know the option does not start, so it is only given to those that print the warning without it
        if(javaMajor() >= NATIVE_ACCESS_WARNS_FROM && spec.jvmArgs().stream().noneMatch(arg -> arg.startsWith("--enable-native-access")))
            command.add(ENABLE_NATIVE_ACCESS);

        command.addAll(spec.jvmArgs());

        command.add("-cp");
        command.add(classpath(cluster));

        if(!cluster)
            command.add(FMPJStarter.MULTICORE_CLASS_NAME);

        command.add(spec.className());
        command.addAll(spec.appArgs());

        return command;
    }

    private int javaMajor()
    {
        if(javaMajor == null)
            javaMajor = javaMajorSource.getAsInt();

        return javaMajor;
    }

    /** The variables the user asked for, plus those that the installation needs the ranks to have. */
    public Map<String, String> environment()
    {
        Map<String, String> env = new HashMap<>(spec.env());

        if(spec.starter() == FMPJStarter.CLUSTER && spec.device().equalsIgnoreCase("ibvdev"))
            env.put("IBVX_HOME", config.ibvxHome());

        return env;
    }

    /** What the threads of the multicore starter find in the class loader of each of them: the working directory, then what the user gave. */
    private String threadsClasspath()
    {
        String userClasspath = spec.userClasspath();

        // With smdev the jar goes in the class path of the threads, which do not see that of the JVM
        if(spec.jarName() != null)
            userClasspath = userClasspath == null ? spec.jarName() : userClasspath + FMPJRuntimeUtil.OS_PATH_SEPARATOR + spec.jarName();

        return userClasspath == null ? spec.wdir() : spec.wdir() + FMPJRuntimeUtil.OS_PATH_SEPARATOR + userClasspath;
    }

    private String classpath(boolean cluster)
    {
        String cp = FMPJClassPath.shared(config.libDir(), spec.device());

        if(cluster)
        {
            cp = cp + FMPJRuntimeUtil.OS_PATH_SEPARATOR + FMPJClassPath.unshared(config.libDir(), spec.device(), spec.wdir());

            if(spec.userClasspath() != null)
                cp = cp + FMPJRuntimeUtil.OS_PATH_SEPARATOR + spec.userClasspath();

            if(spec.jarName() != null)
                cp = cp + FMPJRuntimeUtil.OS_PATH_SEPARATOR + spec.jarName();
        }

        return cp;
    }
}
