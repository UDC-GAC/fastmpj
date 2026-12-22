package es.udc.gac.fastmpj.runtime.external;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;

public abstract class Launcher
{
    protected String name = null;

    protected Launcher(String name)
    {
        this.name = name;
    }

    public static Launcher getLauncher(String name)
    {
        if(name.equals("mpi"))
                return MPILauncher.getInstance();

        if(name.equals("alps"))
                return ALPSLauncher.getInstance();

        throw new FMPJRuntimeException("External launcher <"+name+"> not found!");
    }

    public String getName()
    {
        return name;
    }

    public abstract void Init();
    public abstract void Finalize();
    public abstract int getRank();
    public abstract int getNprocs();
    public abstract String getHostfile();
}
