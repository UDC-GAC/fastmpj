package es.udc.gac.fastmpj.runtime;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger.Level;
import java.util.Calendar;
import java.util.List;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import es.udc.gac.fastmpj.runtime.allocation.Allocation;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationFillupStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationStrategy;

public class FMPJRuntimeUtil
{
    private static final String FMPJ_LIBRARY_NAME = "FastMPJ";
    private static final String FMPJ_VERSION_RESOURCE = "/fastmpj.properties";
    private static final String FMPJ_VERSION_UNKNOWN = "unknown";
    private static final String FMPJ_VERSION = loadVersion();
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJRuntimeUtil.class);

    public static final String OS_SLASH = System.getProperty("file.separator");
    public static final String OS_PATH_SEPARATOR = System.getProperty("path.separator");
    public static final int UNSUPPORTED_OS = -1;
    public static final int UNIX_OS = 0;
    public static final int MAC_OS = 1;
    public static final int WINDOWS_OS = 2;
    public static final String OS_NAME = System.getProperty("os.name");
    public static final String OS_VERSION = System.getProperty("os.version");
    public static final int OS = detectOS(OS_NAME);
    public static final int CPU_BINDING_NONE = 0;
    public static final int CPU_BINDING_CORE = 1;
    public static final int DEFAULT_NP = 1;
    static final FMPJAllocationStrategy DEFAULT_ALLOCATION_STRATEGY = new FMPJAllocationFillupStrategy();
    public static final String JAVA_LIBRARY_PATH = "-Djava.library.path=";
    static final String DEFAULT_DEVICE = "niodev";
    /** The user did not choose a protocol switch limit: each device has its own */
    static final int DEVICE_PSL = 0;
    static final int DEFAULT_DEVICE_PORT = 20000;

    private FMPJRuntimeUtil()
    {}

    /** The version of FastMPJ, or "unknown" if the build did not record it. */
    static String version()
    {
        return FMPJ_VERSION;
    }

    /*
     * The version is read from the "version" key of the fastmpj.properties
     * resource, which the build generates from the project version (single
     * source of truth). If the resource is missing or was not filtered, the
     * version is reported as unknown.
     */
    private static String loadVersion()
    {
        try(InputStream in = FMPJRuntimeUtil.class.getResourceAsStream(FMPJ_VERSION_RESOURCE))
        {
            if(in != null)
            {
                Properties properties = new Properties();
                properties.load(in);
                String version = properties.getProperty("version");

                if(version != null && !version.trim().isEmpty() && !version.contains("${"))
                    return version.trim();
            }
        }
        catch(IOException e)
        {
            // An unreadable resource is reported as an unknown version
        }

        return FMPJ_VERSION_UNKNOWN;
    }

    /** What {@code -v} prints: the version in the first line, so that a script can read it, and the installation. */
    static String versionText()
    {
        return FMPJ_LIBRARY_NAME+" "+FMPJ_VERSION+"\n"
                + "Home:  "+FMPJConfig.get().fmpjHome()+"\n"
                + "Java:  "+System.getProperty("java.version")+" ("+System.getProperty("java.vendor")+"), "+System.getProperty("java.home")+"\n"
                + "OS:    "+OS_NAME+" "+OS_VERSION+" ("+System.getProperty("os.arch")+")\n";
    }

    static void printHeader(JobSpec spec)
    {
        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("#                    "+FMPJ_LIBRARY_NAME+" "+FMPJ_VERSION);
        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("# OS Name         : <"+FMPJRuntimeUtil.OS_NAME+">");
        System.out.println("# OS Version      : <"+FMPJRuntimeUtil.OS_VERSION+">");
        System.out.println("# FMPJ_HOME       : <"+FMPJConfig.get().fmpjHome()+">");
        System.out.println("# JAVA_HOME       : <"+FMPJConfig.get().javaHome()+">");
        System.out.println("# JVM Vendor      : <"+System.getProperty("java.vm.vendor")+">");
        System.out.println("# JVM Version     : <"+System.getProperty("java.version")+">");
        System.out.println(FMPJRuntimeUtil.getSeparator());

        System.out.println("# Device          : <"+spec.device()+">");
        System.out.println("# Number of cores : <"+spec.nprocs()+">");
        System.out.println("# PSL (bytes)     : <"+(spec.psl() == DEVICE_PSL ? "device default" : spec.psl())+">");
        System.out.println(FMPJRuntimeUtil.getSeparator());

        if(spec.className()!=null)
        System.out.println("# MPJ Application : <"+spec.className()+">");
        else
        System.out.println("# MPJ Application : <"+spec.jarName()+">");

        if(spec.appArgsString() != null)
        System.out.println("# MPJ Arguments   : <"+spec.appArgsString()+">");
        else
        System.out.println("# MPJ Arguments   : No arguments specified");

        if(spec.userClasspath()!=null)
        System.out.println("# User Classpath  : <"+spec.userClasspath()+">");
        else
        System.out.println("# User Classpath  : No classpath specified");

        System.out.println(FMPJRuntimeUtil.getSeparator());
    }

    static String getSeparator()
    {
        return("#------------------------------------------------------------");
    }

    static void printJobMap(Allocation allocation)
    {
        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("#                       JOB MAP");
        System.out.println(FMPJRuntimeUtil.getSeparator());

        for(Allocation.Node node: allocation.usedNodes())
            System.out.println("# "+node);
        System.out.println(FMPJRuntimeUtil.getSeparator());
    }

    public static String createMachinesFile(List<String> machinesFile)
    {
        if(machinesFile == null)
            return "hostfile_mock";

        File machines;
        String name = "hostfile";
        Calendar c = Calendar.getInstance();

        name += "_"+
        Integer.toString(c.get(Calendar.DATE))+
        "-"+Integer.toString(c.get(Calendar.MONTH)+1)+
        "-"+Integer.toString(c.get(Calendar.YEAR))+
        "_"+Integer.toString(c.get(Calendar.HOUR_OF_DAY))+
        "-"+Integer.toString(c.get(Calendar.MINUTE))+
        "-"+Integer.toString(c.get(Calendar.SECOND))+
        "-"+Integer.toString(c.get(Calendar.MILLISECOND))+
        "_";

        try
        {
            machines = File.createTempFile(name, null);
            machines.deleteOnExit();

            try (BufferedWriter out = new BufferedWriter(new FileWriter(machines)))
            {
                for(String machine: machinesFile)
                    out.write(machine+"\n");
            }
        }
        catch(IOException ioe)
        {
            LOG.log(Level.ERROR, "Cannot write the temporary machines file", ioe);
            throw new FMPJRuntimeException(ioe);
        }

        String path = machines.getAbsolutePath();
        LOG.log(Level.DEBUG, () -> "Machines file written: path=" + path + ", machines=" + machinesFile.size());

        return path;
    }

    public static Manifest getManifestFromJarFile(String jarName)
    {
        Manifest manifest;

        try
        {
            File tFile = new File(jarName);

            if(tFile.exists())
            {
                try (JarFile jarFile = new JarFile(tFile))
                {
                    manifest = jarFile.getManifest();
                }

                if(manifest == null)
                    throw new FMPJRuntimeException("FastMPJ runtime can not find the manifest in the jar file <"+jarName+">");
            }
            else
                throw new FMPJRuntimeException("FastMPJ runtime can not find the jar file <"+jarName+">. Make sure this is the right path.");
        }
        catch(IOException e)
        {
            throw new FMPJRuntimeException(e);
        }

        return manifest;
    }

    public static String getAppNameFromManifestFile(Manifest manifest)
    {
        /* Extracts class name from the manifest file */
        String appName = manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);

        if(appName == null)
            throw new FMPJRuntimeException("FastMPJ runtime can not find the MAIN_CLASS attribute in the jar file manifest");

        LOG.log(Level.DEBUG, () -> "Main class of the jar: " + appName);

        return appName;
    }

    public static String CPUBindingToString(int cpuBinding)
    {
        switch(cpuBinding)
        {
            case CPU_BINDING_NONE: return "none";
            case CPU_BINDING_CORE: return "core";
            default: throw new FMPJRuntimeException("Incorrect CPU binding policy <"+cpuBinding+">");
        }
    }

    public static int CPUBindingToInt(String cpuBinding)
    {
        if(cpuBinding.equalsIgnoreCase("none"))
            return FMPJRuntimeUtil.CPU_BINDING_NONE;

        if(cpuBinding.equalsIgnoreCase("core"))
            return FMPJRuntimeUtil.CPU_BINDING_CORE;

        return FMPJRuntimeUtil.CPU_BINDING_NONE;
    }

    private static int detectOS(String name)
    {
        if(name.toLowerCase().indexOf( "nix") >=0 || name.indexOf( "nux") >=0)
            return UNIX_OS;
        else if(name.toLowerCase().indexOf( "win" ) >= 0)
            return WINDOWS_OS;
        else if(name.toLowerCase().indexOf( "mac" ) >= 0)
            return MAC_OS;
        else
            return UNSUPPORTED_OS;
    }

}
