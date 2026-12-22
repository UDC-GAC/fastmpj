package es.udc.gac.fastmpj.runtime.external;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;

public class MPILauncher extends Launcher
{
    private static MPILauncher instance = null;

    private MPILauncher(String name)
    {
        super(name);
    }

    public static Launcher getInstance()
    {
        if(instance == null)
            MPILauncher.createInstance();
        return instance;
    }

    private synchronized static void createInstance()
    {
        System.loadLibrary("mpi_spawner");
        instance = new MPILauncher("MPILauncher");
    }

    @Override
    public void Init()
    {
        MPI_Init();
    }

    @Override
    public void Finalize()
    {
        MPI_Finalize();
    }

    @Override
    public int getRank()
    {
        return MPI_Get_Rank();
    }

    @Override
    public int getNprocs()
    {
        return MPI_Get_Nprocs();
    }

    @Override
    public String getHostfile()
    {
        List<String> machinesFile = new ArrayList<>();

        if(MPI_Get_Nprocs() == 1)
        {
            try
            {
                            machinesFile.add(java.net.InetAddress.getLocalHost().getHostName());
            }
            catch (java.net.UnknownHostException e)
            {
                throw new FMPJRuntimeException(e);
            }
        }
        else
            MPI_Get_Hostfile(machinesFile);

        return FMPJRuntimeUtil.createMachinesFile(machinesFile);
    }

    private native void MPI_Init();
    private native void MPI_Finalize();
    private native int MPI_Get_Rank();
    private native int MPI_Get_Nprocs();
    private native void MPI_Get_Hostfile(List<String> machinesFile);
}
