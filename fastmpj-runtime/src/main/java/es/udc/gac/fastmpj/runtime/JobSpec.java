package es.udc.gac.fastmpj.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.starter.FMPJStarter;

/**
 * What the user asked to run: the application and how to run it. It has nothing of the machine where the job is
 * started (no paths of the installation, no command line): whoever starts the processes derives them from its own.
 * It does not change once built.
 *
 * <p>It travels to the daemons in a {@code StartJob} frame, encoded by
 * {@link es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJobCodec}.
 */
public final class JobSpec
{
    private final int nprocs;
    private final int psl;
    private final int devicePort;
    private final String device;
    private final String wdir;
    private final String jarName;
    private final String className;
    private final String userClasspath;
    private final int cpuBinding;
    private final boolean displayBinding;
    private final List<String> jvmArgs;
    private final List<String> appArgs;
    private final Map<String, String> env;
    private final boolean tagOutput;

    private JobSpec(Builder builder)
    {
        this.nprocs = builder.nprocs;
        this.psl = builder.psl;
        this.devicePort = builder.devicePort;
        this.device = builder.device;
        this.wdir = builder.wdir;
        this.jarName = builder.jarName;
        this.className = builder.className;
        this.userClasspath = builder.userClasspath;
        this.cpuBinding = builder.cpuBinding;
        this.displayBinding = builder.displayBinding;
        this.jvmArgs = List.copyOf(builder.jvmArgs);
        this.appArgs = List.copyOf(builder.appArgs);
        this.env = Map.copyOf(builder.env);
        this.tagOutput = builder.tagOutput;
    }

    public static Builder builder()
    {
        return new Builder();
    }

    public static final class Builder
    {
        private int nprocs = FMPJRuntimeUtil.DEFAULT_NP;
        private int psl = FMPJRuntimeUtil.DEVICE_PSL;
        private int devicePort = FMPJRuntimeUtil.DEFAULT_DEVICE_PORT;
        private String device = FMPJRuntimeUtil.DEFAULT_DEVICE;
        private String wdir = System.getProperty("user.dir");
        private String jarName = null;
        private String className = null;
        private String userClasspath = null;
        private int cpuBinding = FMPJRuntimeUtil.CPU_BINDING_NONE;
        private boolean displayBinding = false;
        private List<String> jvmArgs = List.of();
        private List<String> appArgs = List.of();
        private Map<String, String> env = Map.of();
        private boolean tagOutput = false;

        private Builder()
        {}

        private Builder(JobSpec spec)
        {
            this.nprocs = spec.nprocs;
            this.psl = spec.psl;
            this.devicePort = spec.devicePort;
            this.device = spec.device;
            this.wdir = spec.wdir;
            this.jarName = spec.jarName;
            this.className = spec.className;
            this.userClasspath = spec.userClasspath;
            this.cpuBinding = spec.cpuBinding;
            this.displayBinding = spec.displayBinding;
            this.jvmArgs = spec.jvmArgs;
            this.appArgs = spec.appArgs;
            this.env = spec.env;
            this.tagOutput = spec.tagOutput;
        }

        public Builder nprocs(int nprocs)
        {
            this.nprocs = nprocs;
            return this;
        }

        public Builder psl(int psl)
        {
            this.psl = psl;
            return this;
        }

        public Builder devicePort(int devicePort)
        {
            this.devicePort = devicePort;
            return this;
        }

        public Builder device(String device)
        {
            this.device = device;
            return this;
        }

        public Builder wdir(String wdir)
        {
            this.wdir = wdir;
            return this;
        }

        public Builder jarName(String jarName)
        {
            this.jarName = jarName;
            return this;
        }

        public Builder className(String className)
        {
            this.className = className;
            return this;
        }

        /** The class path that the user gave, null if none. */
        public Builder userClasspath(String userClasspath)
        {
            this.userClasspath = userClasspath;
            return this;
        }

        public Builder cpuBinding(int cpuBinding)
        {
            this.cpuBinding = cpuBinding;
            return this;
        }

        public Builder displayBinding(boolean displayBinding)
        {
            this.displayBinding = displayBinding;
            return this;
        }

        /** The options for the JVM that the user gave. */
        public Builder jvmArgs(List<String> jvmArgs)
        {
            this.jvmArgs = new ArrayList<>(jvmArgs);
            return this;
        }

        public Builder appArgs(List<String> appArgs)
        {
            this.appArgs = new ArrayList<>(appArgs);
            return this;
        }

        /** The environment variables that the user asked for. */
        public Builder env(Map<String, String> env)
        {
            this.env = new HashMap<>(env);
            return this;
        }

        public Builder tagOutput(boolean tagOutput)
        {
            this.tagOutput = tagOutput;
            return this;
        }

        /** @throws IllegalStateException if there is no application: the main class is needed, also when the user gave a jar */
        public JobSpec build()
        {
            if(className == null && jarName == null)
                throw new IllegalStateException("A job needs an application: a class or a jar");

            return new JobSpec(this);
        }
    }

    /** The same job with another number of processes (the machines of the job can decide it when the user did not). */
    public JobSpec withNprocs(int nprocs)
    {
        return new Builder(this).nprocs(nprocs).build();
    }

    public int nprocs()
    {
        return nprocs;
    }

    /** The protocol switch limit in bytes, or 0 if the user did not choose one and the device uses its own */
    public int psl()
    {
        return psl;
    }

    public int devicePort()
    {
        return devicePort;
    }

    public String device()
    {
        return device;
    }

    public String wdir()
    {
        return wdir;
    }

    /** The jar the user gave, null if the user gave a class. */
    public String jarName()
    {
        return jarName;
    }

    public String className()
    {
        return className;
    }

    /** The class path that the user gave, null if none. */
    public String userClasspath()
    {
        return userClasspath;
    }

    public int cpuBinding()
    {
        return cpuBinding;
    }

    public boolean displayBinding()
    {
        return displayBinding;
    }

    public List<String> jvmArgs()
    {
        return jvmArgs;
    }

    public List<String> appArgs()
    {
        return appArgs;
    }

    public Map<String, String> env()
    {
        return env;
    }

    public boolean tagOutput()
    {
        return tagOutput;
    }

    /** How the ranks are started: smdev runs them as threads of one JVM and the other devices start one JVM for each. */
    public int starter()
    {
        return device.equalsIgnoreCase("smdev") ? FMPJStarter.MULTICORE : FMPJStarter.CLUSTER;
    }

    /** The arguments of the application separated by spaces; null if it has none. */
    public String appArgsString()
    {
        return appArgs.isEmpty() ? null : String.join(" ", appArgs);
    }

    /** The values of the environment variables are not shown: they may be secrets. */
    @Override
    public String toString()
    {
        return "np=" + nprocs
                + ", starter=" + (starter() == FMPJStarter.CLUSTER ? "cluster" : "multicore")
                + ", device=" + device + ", devicePort=" + devicePort + ", psl=" + psl
                + ", workDir=" + wdir
                + ", cpuBind=" + FMPJRuntimeUtil.CPUBindingToString(cpuBinding) + ", displayBinding=" + displayBinding
                + ", jar=" + jarName + ", class=" + className + ", userClasspath=" + userClasspath
                + ", tagOutput=" + tagOutput
                + ", jvmArgs=" + jvmArgs + ", appArgs=" + appArgs
                + ", envVariables=" + env.keySet();
    }
}
