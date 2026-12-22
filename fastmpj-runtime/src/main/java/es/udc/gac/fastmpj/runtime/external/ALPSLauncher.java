package es.udc.gac.fastmpj.runtime.external;

import java.io.File;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;

public class ALPSLauncher extends Launcher
{
    private static ALPSLauncher instance = null;
    private Map<String,String> map = null;

    private ALPSLauncher(String name)
    {
        super(name);
    }

    public static Launcher getInstance()
    {
        if(instance == null)
            ALPSLauncher.createInstance();
        return instance;
    }

    private synchronized static void createInstance()
    {
        instance = new ALPSLauncher("ALPSLauncher");
    }

    @Override
    public void Init()
    {
        this.map = System.getenv();
    }

    @Override
    public void Finalize()
    {
        this.map = null;
    }

    @Override
    public int getRank()
    {
        String rank = map.get("FMPJ_PMI_RANK");

        if(rank == null)
            throw new FMPJRuntimeException("An unexpected error has occurred!");

        return Integer.parseInt(rank);
    }

    @Override
    public int getNprocs()
    {
        String nprocs = map.get("FMPJ_PMI_NPROCS");

        if(nprocs == null)
            throw new FMPJRuntimeException("An unexpected error has occurred!");

        String local_nprocs = map.get("FMPJ_PMI_LOCAL_NPROCS");

        if(local_nprocs == null)
            throw new FMPJRuntimeException("An unexpected error has occurred!");

        System.setProperty("mpj.lnprocs",local_nprocs);

        return Integer.parseInt(nprocs);
    }

    @Override
    public String getHostfile()
    {
        String hostfile = map.get("FMPJ_PMI_HOSTFILE");

        if(hostfile == null)
            throw new FMPJRuntimeException("An unexpected error has occurred!");

        File f = new File(hostfile);

        if(f.exists() && f.isFile() && f.canRead())
            return hostfile;
        else
            throw new FMPJRuntimeException("An unexpected error has occurred!");
        }
}
