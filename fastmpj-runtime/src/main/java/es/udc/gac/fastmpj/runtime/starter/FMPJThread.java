package es.udc.gac.fastmpj.runtime.starter;

import java.lang.System.Logger.Level;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;

import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;

public class FMPJThread extends Thread
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJThread.class);

    private String[] AppArgs;
    private int myRank;
    private String myBinding;
    private String topologyFile;
    private String className;
    private  URLClassLoader ucl;

    public FMPJThread(int myRank, String myBinding, String topologyFile, URL[] unsharedClasspath, String className, String[] AppArgs)
    {
        this.AppArgs = AppArgs;
        this.myRank = myRank;
        this.myBinding = myBinding;
        this.topologyFile = topologyFile;
        this.className = className;
        ucl = new URLClassLoader(unsharedClasspath);
    }

    @Override
    public void run()
    {
        try
        {
            /* Setting the class loader */
            Thread.currentThread().setContextClassLoader(ucl);

            /* Setting -Dmpj.rank  property (thread rank) */
            System.setProperty("mpj.rank", Integer.toString(myRank));

            if(myBinding != null)
                /* Setting -Dcpu.bind property (my thread CPU binding) */
                System.setProperty("cpu.bind", myBinding);

            if(topologyFile != null)
                /* Setting -Dhowloc.topology property */
                System.setProperty("hwloc.topology", topologyFile);

            LOG.log(Level.DEBUG, () -> "Rank thread started: rank=" + myRank + ", class=" + className + ", cpuBinding=" + myBinding);

            Class<?>  c = Class.forName(className, true, ucl);
            Method m  = c.getMethod("main", new Class<?>[]{AppArgs.getClass()});

            LOG.log(Level.DEBUG, () -> "Invoking the main method: rank=" + myRank + ", class=" + className);

            m.setAccessible(true);
            m.invoke(null, new Object[]{AppArgs});
        }
        catch(ClassNotFoundException e)
        {
            LOG.log(Level.ERROR, () -> "Application class not found: rank=" + myRank + ", class=" + className, e);
            throw  new FMPJRuntimeException(e);
        }
        catch(NoSuchMethodException e)
        {
            LOG.log(Level.ERROR, () -> "The application class has no main(String[]) method: rank=" + myRank + ", class=" + className, e);
            throw new FMPJRuntimeException(e);
        }
        catch(IllegalAccessException e)
        {
            LOG.log(Level.ERROR, () -> "Cannot access the main method of the application: rank=" + myRank + ", class=" + className, e);
            throw new FMPJRuntimeException(e);
        }
        catch (IllegalArgumentException e)
        {
            LOG.log(Level.ERROR, () -> "Cannot invoke the main method of the application: rank=" + myRank + ", class=" + className, e);
            throw new FMPJRuntimeException(e);
        }
        catch (InvocationTargetException e)
        {
            // The exception that the application threw is the cause
            LOG.log(Level.ERROR, () -> "The application failed: rank=" + myRank + ", class=" + className, e.getCause() != null ? e.getCause() : e);
            throw new FMPJRuntimeException(e);
        }

        LOG.log(Level.DEBUG, () -> "Rank thread finished: rank=" + myRank);
    }
}
