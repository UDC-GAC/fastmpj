package es.udc.gac.fastmpj.runtime.external;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.jar.Manifest;

import es.udc.gac.fastmpj.runtime.FMPJ;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.starter.FMPJStarter;

public class FMPJRun
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJRun.class);

    private FMPJRun()
    {}

    public static void main(String args[])
    {
        FMPJ.runMain("FMPJRun", () -> run(args));
    }

    private static void run(String args[])
    {
        if(args.length < 6)
            throw new FMPJRuntimeException("java [JVM_ARGS] es.udc.gac.fastmpj.runtime.external.FMPJRun DEVICE NTHREADS PSL DPORT LAUNCHER JAVA_APP [APP_ARGS]");

        String dev = args[0];
        Integer nthreads = Integer.parseInt(args[1]);
        Integer psl = Integer.parseInt(args[2]);
        Integer dport = Integer.parseInt(args[3]);
        Launcher launcher = Launcher.getLauncher(args[4]);
        String className = args[5];
        Integer rank = null;
        Integer nprocs = null;
        String hostfile = null;
        String[] AppArgs = null;

        LOG.log(Level.INFO, () -> "Using an external launcher: name=" + launcher.getName() + ", device=" + dev);

        if(className.endsWith(".jar"))
        {
            Manifest manifest = FMPJRuntimeUtil.getManifestFromJarFile(className);
            className = FMPJRuntimeUtil.getAppNameFromManifestFile(manifest);
            // The Class-Path of the manifest needs no handling: fmpjrun-ext puts the jar in the class path
        }

        //Device to use
        System.setProperty("xxdev.dev",dev.toLowerCase());

        if(!dev.equalsIgnoreCase("mpidev"))
        {
            launcher.Init();
            rank = launcher.getRank();
            System.setProperty("mpj.rank",rank.toString());
            nprocs = launcher.getNprocs();

            if(dev.equalsIgnoreCase("smdev"))
            {
                if(nprocs != 1)
                {
                    launcher.Finalize();
                    throw new FMPJRuntimeException("When using the <smdev> device, the number of processes must be 1. Please, use the -nt parameter of the fmpjrun-ext command to specify the number of threads to be launched");
                }

                if(nthreads <= 0)
                {
                    launcher.Finalize();
                    throw new FMPJRuntimeException("The number of threads for the <smdev> device must be >=1");
                }
                nprocs = nthreads;
            }
            else
            {
                hostfile = launcher.getHostfile();
                System.setProperty("mpj.hostfile",hostfile);
            }

            System.setProperty("mpj.nprocs",nprocs.toString());
            System.setProperty("xxdev.psl",psl.toString());
            System.setProperty("xxdev.port",dport.toString());
            launcher.Finalize();
        }

        if(dev.equalsIgnoreCase("smdev"))
        {
            AppArgs = new String[(args.length-5)];
            System.arraycopy(args, 5, AppArgs, 0, AppArgs.length);
            // The starter needs the main class, which is not args[5] when the application is a jar
            AppArgs[0] = className;
            className = FMPJStarter.MULTICORE_CLASS_NAME;
        }
        else
        {
            AppArgs = new String[(args.length-6)];

            if(AppArgs.length > 0)
                System.arraycopy(args, 6, AppArgs, 0, AppArgs.length);
        }

        if(LOG.isLoggable(Level.DEBUG))
        {
            LOG.log(Level.DEBUG, "Arguments: " + Arrays.toString(args));
            LOG.log(Level.DEBUG, "Class paths: java.class.path=" + System.getProperty("java.class.path") + ", user.classpath="
                    + System.getProperty("user.classpath"));
            LOG.log(Level.DEBUG, "Application: class=" + className + ", arguments=" + Arrays.toString(AppArgs));

            if(!dev.equalsIgnoreCase("mpidev"))
            {
                LOG.log(Level.DEBUG, "Process properties: xxdev.dev=" + dev + ", mpj.rank=" + rank + ", mpj.nprocs=" + nprocs + ", xxdev.psl=" + psl
                        + ", xxdev.port=" + dport + ", mpj.hostfile=" + hostfile);

                if(hostfile != null)
                {
                    try
                    {
                        LOG.log(Level.DEBUG, "Machines of the hostfile: " + Files.readAllLines(Path.of(hostfile)));
                    }
                    catch(IOException ioe)
                    {
                        LOG.log(Level.WARNING, "The hostfile cannot be read: path=" + hostfile, ioe);
                    }
                }
            }
        }

        FMPJRun.startMainMethod(className, AppArgs);
    }

    static void startMainMethod(String className, String AppArgs[])
    {
        Object[] parameters = new Object[1];
        Class<?>[] parameterTypes = new Class<?>[1];

        parameters[0] = AppArgs;
        parameterTypes[0] = AppArgs.getClass();

        try
        {
            Class<?> cl = Class.forName(className);
            Method method = cl.getMethod("main", parameterTypes);

            LOG.log(Level.DEBUG, () -> "Invoking the main method: class=" + className);

            method.invoke(null, parameters);
        }
        catch (ClassNotFoundException e) {
            throw new FMPJRuntimeException(e);
        }
        catch (NoSuchMethodException e) {
            throw new FMPJRuntimeException(e);
        }
        catch (SecurityException e) {
            throw new FMPJRuntimeException(e);
        }
        catch (IllegalAccessException e) {
            throw new FMPJRuntimeException(e);
        }
        catch (IllegalArgumentException e) {
            throw new FMPJRuntimeException(e);
        }
        catch (InvocationTargetException e) {
            // The exception of the application is what explains the failure, not the reflection that invoked it
            throw new FMPJRuntimeException(e.getCause() != null ? e.getCause() : e);
        }
    }
}
