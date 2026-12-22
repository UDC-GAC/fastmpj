package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.FMPJUsageException;

/** The class paths of the JVMs of the ranks, in the installation of the machine that starts them: {@code lib} is its lib directory, which ends with the file separator. */
public final class FMPJClassPath
{
    /** The jars of the lib directory that are not a device: every other jar is the jar of a device, which {@code -dev} names. */
    private static final Set<String> LIBRARY_JARS = Set.of("runtime", "mpj", "xxdev", "mpj-examples", "jhwloc", "smdev-shared", "smdev-unshared");

    private FMPJClassPath()
    {}

    /**
     * The devices that the lib directory has: the jar of each one is what {@link #unshared} puts in the class path of the ranks, and
     * smdev has two.
     */
    private static Set<String> devices(String lib)
    {
        Set<String> devices = new TreeSet<>();
        String[] files = new File(lib).list();

        if(files == null)
            return devices;

        Set<String> present = new TreeSet<>();

        for(String file : files)
            if(file.endsWith(".jar"))
                present.add(file.substring(0, file.length() - ".jar".length()));

        for(String jar : present)
            if(!LIBRARY_JARS.contains(jar))
                devices.add(jar);

        if(present.contains("smdev-shared") && present.contains("smdev-unshared"))
            devices.add("smdev");

        return devices;
    }

    /**
     * Checks that the installation has the device that a job asks for, before anything is started for it.
     *
     * @param lib the lib directory of the installation, which ends with the file separator
     * @throws FMPJUsageException the device is not there: it says which are
     */
    public static void requireDevice(String lib, String device)
    {
        Set<String> devices = devices(lib);

        if(devices.contains(device))
            return;

        String missing = device.equals("smdev") ? "smdev-shared.jar or smdev-unshared.jar" : device + ".jar";

        throw new FMPJUsageException(device + ": device not found (" + lib + missing + " does not exist); "
                + (devices.isEmpty() ? "there is no device in " + lib : "the devices of this installation are " + String.join(", ", devices)));
    }

    /** What the JVM that starts the ranks has in its class path; the ranks of smdev are threads of that JVM. */
    public static String shared(String lib, String device)
    {
        String cp = lib + "runtime.jar";

        if(device.equalsIgnoreCase("smdev"))
        {
            cp = cp.concat(FMPJRuntimeUtil.OS_PATH_SEPARATOR + lib + "jhwloc.jar");
            cp = cp.concat(FMPJRuntimeUtil.OS_PATH_SEPARATOR + lib + "smdev-shared.jar");
        }

        return cp;
    }

    /**
     * What each rank loads with a class loader of its own, so that the ranks of smdev, which share a JVM, do not
     * share the static state of the library. The ranks of the other devices, one JVM each, also look in the working directory.
     */
    public static String unshared(String lib, String device, String wdir)
    {
        String sep = FMPJRuntimeUtil.OS_PATH_SEPARATOR;
        String cp = lib + "mpj.jar" + sep + lib + "xxdev.jar" + sep + lib + "jhwloc.jar" + sep + lib + "mpj-examples.jar";

        if(device.equalsIgnoreCase("smdev"))
            cp = cp.concat(sep + lib + "smdev-unshared.jar");
        else
            cp = cp.concat(sep + lib + device + ".jar" + sep + wdir);

        return cp;
    }
}
