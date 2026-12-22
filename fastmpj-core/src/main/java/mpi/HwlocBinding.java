package mpi;

import java.util.EnumSet;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.jhwloc.HWLOC;
import es.udc.gac.jhwloc.HwlocCPUSet;
import es.udc.gac.jhwloc.HwlocEnumTypes.HwlocCPUBindFlags;
import es.udc.gac.jhwloc.HwlocException;
import es.udc.gac.jhwloc.HwlocObject;
import es.udc.gac.jhwloc.HwlocTopology;

/*
 * All the code of the mpi package that depends on jhwloc lives in this class,
 * so that neither the jhwloc jar nor its native library are needed unless CPU
 * binding is requested. Do not reference this class from anywhere but
 * MPIUtil.CPUBinding(), which handles the linkage errors raised when jhwloc
 * is not available.
 */
final class HwlocBinding
{
    private static final System.Logger LOG = System.getLogger(HwlocBinding.class.getName());

    private HwlocBinding()
    {}

    /* The user asked for a binding that cannot be done: it is told even with the log off, because the process runs unbound */
    private static String failure(String problem, String cpuBinding)
    {
        System.err.println("WARNING: CPU binding error: " + problem + ". CPU binding is ignored");
        LOG.log(System.Logger.Level.WARNING, () -> "CPU binding ignored: reason=" + problem + ", cpu.bind=" + cpuBinding);
        return null;
    }

    /**
     * Binds the calling process/thread as specified by the cpu.bind property.
     *
     * @return a description of the binding to be displayed, or null if there is nothing to display
     */
    static String bind(Device device, String cpuBinding, String topologyFile)
    {
        HwlocTopology topo = new HwlocTopology();

        if(topo.init() != 0)
        {
            return failure("the hwloc topology could not be initialized", cpuBinding);
        }

        try
        {
            /* Use the topology exported by the launcher (see JHwlocUtil) instead of discovering it again */
            if(topo.set_xml(topologyFile) == -1)
            {
                return failure("the hwloc topology file " + topologyFile + " could not be loaded", cpuBinding);
            }

            /* A topology loaded from XML is not bound to this machine, so binding is disabled unless this flag is set before loading it */
            if(topo.set_flags(EnumSet.of(HWLOC.TOPOLOGY_FLAG_IS_THISSYSTEM)) == -1)
            {
                return failure("the flags of the hwloc topology could not be set", cpuBinding);
            }

            if(topo.load() == -1)
            {
                return failure("the hwloc topology could not be loaded", cpuBinding);
            }

            return doCPUBinding(topo, cpuBinding, device);
        }
        catch(HwlocException e)
        {
            System.err.println("WARNING: CPU binding error: " + e.getMessage());
            LOG.log(System.Logger.Level.WARNING, "CPU binding failed: cpu.bind=" + cpuBinding, e);
            return null;
        }
        finally
        {
            topo.destroy();
        }
    }

    private static String doCPUBinding(HwlocTopology topo, String cpuBinding, Device device)
    {
        /*
         * Examples:
         * 		-Dcpu.bind=core:0[:true]
         * 		-Dcpu.bind=none:true
         */
        String tokens[] = cpuBinding.split(":");

        if(tokens.length == 0)
        {
            return failure("cpu.bind is not valid (" + cpuBinding + ")", cpuBinding);
        }

        if(tokens[0].equalsIgnoreCase("none"))
        {
            if(tokens.length >= 2 && tokens[1].equalsIgnoreCase("true"))
                return getCPUBinding(topo, device);

            return null;
        }

        if(tokens[0].equalsIgnoreCase("core"))
        {
            try
            {
                int myncore;

                if(tokens.length >= 2)
                    myncore = Integer.parseInt(tokens[1]);
                else
                {
                    return failure("cpu.bind=core needs the number of a core (" + cpuBinding + ")", cpuBinding);
                }

                int ncores = topo.get_nbobjs_by_type(HWLOC.OBJ_CORE);

                if(myncore < 0 || myncore >= ncores)
                {
                    return failure("cpu.bind does not name a core of this machine (" + cpuBinding + ")", cpuBinding);
                }

                HwlocObject mycore = topo.get_obj_by_type(HWLOC.OBJ_CORE, myncore);
                topo.set_cpubind(mycore.getCPUSet(), getBindFlags(device));
            }
            catch(NumberFormatException nfe)
            {
                return failure("the core in cpu.bind is not a number (" + cpuBinding + ")", cpuBinding);
            }
        }

        /* Do we have to display the binding? */
        if(tokens.length >= 3 && tokens[2].equalsIgnoreCase("true"))
            return getCPUBinding(topo, device);

        return null;
    }

    private static String getCPUBinding(HwlocTopology topo, Device device)
    {
        HwlocCPUSet cpuset = HwlocCPUSet.alloc();
        cpuset.zero();

        int rc = topo.get_cpubind(cpuset, getBindFlags(device));

        if(rc != 0 || cpuset.iszero())
            return "is not bound";

        return "bound to "+cpuset;
    }

    /*
     * With smdev every rank is a thread of the same process, so each thread is
     * bound individually. The rest of the devices run one process per rank.
     */
    private static EnumSet<HwlocCPUBindFlags> getBindFlags(Device device)
    {
        if(device.getDeviceName().equalsIgnoreCase("smdev"))
            return EnumSet.of(HWLOC.CPUBIND_THREAD);

        return EnumSet.of(HWLOC.CPUBIND_PROCESS);
    }
}
