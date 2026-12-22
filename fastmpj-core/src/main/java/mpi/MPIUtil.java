package mpi;

import java.util.Map;

import es.udc.gac.fastmpj.xxdev.Device;

class MPIUtil
{
    private static final System.Logger LOG = System.getLogger(MPIUtil.class.getName());

    private static String binding = null;

    private MPIUtil()
    {}

    /**
     * Auxiliary function to obtain the message size in a collective operation
     * <p>
     *
     *
     * @param vector size vector
     * @param total number of sizes
     * @return size value
     */
    static int mean(int [] vector, int total)
    {
        int count = 0;
        int i;
        for (i=0;i<total;i++)
            count += vector[i];

        count = count/total;
        return count;
    }

    /**
     * The largest of the counts of a *v collective (0 if there is none)
     */
    static int max(int[] counts)
    {
        int largest = 0;

        for(int count : counts)
            largest = Math.max(largest, count);

        return largest;
    }

    /**
     * Size in bytes of an element of the array of a buffer, to know how many bytes a count of items is. The elements of an array of objects
     * are serialized and have no fixed size: they count as the largest primitive.
     */
    static int elementBytes(Object array)
    {
        Class<?> element = array.getClass().getComponentType();

        if(element == byte.class || element == boolean.class)
            return 1;

        if(element == short.class || element == char.class)
            return 2;

        if(element == int.class || element == float.class)
            return 4;

        return 8;
    }

    /**
     * Auxiliary function for *v collectives.
     * <p>
     *
     *
     *
     * @param inf lower limit
     * @param sup higher limit
     * @param count number of items in each process
     * @return addition of elements in count between the limits
     */
    static int counts(int inf, int sup, int [] count)
    {
        int i;
        int tot = 0;
        for (i=inf; i<=sup; i++)
            tot += count[i];

        return tot;
    }

    /** Like offset(int,int,int[]) for a datatype with several elements per item (a pair has two): the position in the array. */
    static int offset (int recvoffset, int num, int [] recvcounts, int size)
    {
        return recvoffset + (offset(0, num, recvcounts) * size);
    }

    /**
     * Auxiliary function for *v collectives.
     * <p>
     *
     *
     *
     * @param recvoffset initial offset
     * @param num number of processes
     * @param recvcounts number of items in each process
     * @return real offset
     */
    static int offset (int recvoffset, int num, int [] recvcounts)
    {
        int i;
        int tot = 0;
        for (i= 0; i<num;i++)
            tot += recvcounts[i];

        return (recvoffset+tot);
    }

    /**
     * Create a temporary buffer for intermediate operations.
     *
     * @param datatype data type of each item in temporary buffer
     * @param count number of items in temporary buffer
     * @return temporary buffer
     */
    static Object createTemporaryBuffer(Datatype datatype, int count)
    {
        return datatype.createArray(count);
    }

    /**
     * Access to properties in configuration file. If an exception occurs, it
     * returns a default value.
     *
     * @param properties Map representing properties file
     * @param key key in properties file
     * @param def property's default value
     * @return property's value
     */
    static int getProp(Map<String,String> properties, String key, int def)
    {
        String value = properties.get(key);

        if(value==null)
            return def;
        else
        {
            try{
                return Integer.parseInt(value);
            }
            catch(Exception e)
            {
                return def;
            }
        }
    }

    /*
     * A binding by core was asked for: a rank that cannot do it must not run unbound, so it is an error. Showing the binding is only
     * information, so what stops that is a warning.
     */
    static String bindingFailed(String problem, String cpuBinding, Throwable cause) throws MPIException
    {
        if(cpuBinding.split(":", 2)[0].equalsIgnoreCase("core"))
        {
            LOG.log(System.Logger.Level.ERROR, () -> "CPU binding failed: reason=" + problem + ", cpu.bind=" + cpuBinding, cause);
            throw new MPIErrOther("Error in MPI.Init() method: CPU binding failed: " + problem);
        }

        System.err.println("WARNING: CPU binding error: " + problem + ". The binding cannot be displayed");
        LOG.log(System.Logger.Level.WARNING, () -> "CPU binding ignored: reason=" + problem + ", cpu.bind=" + cpuBinding, cause);
        return null;
    }

    static void CPUBinding(Device device) throws MPIException
    {
        String cpuBinding = System.getProperty("cpu.bind");

        /* No binding and nothing to display: jhwloc is not needed */
        if(cpuBinding == null || cpuBinding.equalsIgnoreCase("none"))
            return;

        String topologyFile = System.getProperty("hwloc.topology");

        if(topologyFile == null)
        {
            bindingFailed("the hwloc.topology property is not set", cpuBinding, null);
            return;
        }

        /*
         * jhwloc is optional: HwlocBinding is the only class that uses it and it
         * is not loaded unless CPU binding is requested. A LinkageError means that
         * the jhwloc jar (NoClassDefFoundError) or its native library
         * (UnsatisfiedLinkError) is missing.
         */
        try
        {
            binding = HwlocBinding.bind(device, cpuBinding, topologyFile);
        }
        catch(LinkageError e)
        {
            bindingFailed("the jhwloc library is not available (" + e + ")", cpuBinding, e);
        }
    }

    static void showCPUBinding()
    {
        if(binding != null)
            System.out.println("["+MPI.Get_processor_name()+"] Rank "+MPI.COMM_WORLD.Rank()+" "+binding);
    }
}
