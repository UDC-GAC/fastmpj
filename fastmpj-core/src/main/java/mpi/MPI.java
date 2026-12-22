package mpi;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * The MPI environment: the methods that start and end it, and the predefined constants, datatypes, operations, communicators and groups.
 */
public class MPI
{
    private static final double TENTO9 = 1e9;
    private static final int VERSION = 1;
    private static final int SUBVERSION = 2;
    private static final int COMM_WORLD_CONTEXT = 0;
    private static final int COMM_SELF_CONTEXT = 2;
    static final int MAX_TAG_VALUE = 32767;
    private static final int WTICK_ITERS = 5000000;

    private static Device device = null;
    private static boolean initialized = false;
    private static boolean finalized = false;
    /* The thread that called Init (smdev runs each rank with its own copy of this class, so this is per rank) */
    private static Thread mainThread;
    private static BufferMPI buffer = null;

    /** Upper bound, in bytes, on the fixed overhead that a buffered send adds to its message in the attached buffer (MPI-1.3 3.6.1). It is 0: a message takes the bytes that {@code Pack_size} returns for it. */
    public static int BSEND_OVERHEAD = 0;

    /* PREDEFINED BASIC DATA TYPES IN MPJ */
    /** Datatype of a Java {@code byte}. */
    public static final Datatype BYTE = ByteBasicDatatype.getInstance();
    /** Datatype of a Java {@code char}. */
    public static final Datatype CHAR = CharBasicDatatype.getInstance();
    /** Datatype of a Java {@code short}. */
    public static final Datatype SHORT = ShortBasicDatatype.getInstance();
    /** Datatype of a Java {@code boolean}. */
    public static final Datatype BOOLEAN = BooleanBasicDatatype.getInstance();
    /** Datatype of a Java {@code int}. */
    public static final Datatype INT = IntBasicDatatype.getInstance();
    /** Datatype of a Java {@code long}. */
    public static final Datatype LONG = LongBasicDatatype.getInstance();
    /** Datatype of a Java {@code float}. */
    public static final Datatype FLOAT = FloatBasicDatatype.getInstance();
    /** Datatype of a Java {@code double}. */
    public static final Datatype DOUBLE = DoubleBasicDatatype.getInstance();
    /**
     * Datatype of a serializable Java object; the objects are serialized in the send and rebuilt in the receive.
     */
    public static final Datatype OBJECT = ObjectBasicDatatype.getInstance();
    /** Datatype of the data that {@code Pack} writes and {@code Unpack} reads. */
    public static final Datatype PACKED = PackedBasicDatatype.getInstance();
    /** Marker for the upper bound of a derived datatype. */
    public static final Datatype UB = UbBasicDatatype.getInstance();
    /** Marker for the lower bound of a derived datatype. */
    public static final Datatype LB = LbBasicDatatype.getInstance();

    /* PREDEFINED DERIVED DATA TYPES IN MPJ */
    /** A pair of consecutive {@code short}, the value and its location, for {@link #MAXLOC} and {@link #MINLOC} (mpiJava 1.2 4.9). */
    public static final Datatype SHORT2 = new Contiguous(2, (BasicDatatype)MPI.SHORT, "MPI.SHORT2");
    /** A pair of consecutive {@code int}, the value and its location, for {@link #MAXLOC} and {@link #MINLOC} (mpiJava 1.2 4.9). */
    public static final Datatype INT2 = new Contiguous(2, (BasicDatatype)MPI.INT, "MPI.INT2");
    /** A pair of consecutive {@code long}, the value and its location, for {@link #MAXLOC} and {@link #MINLOC} (mpiJava 1.2 4.9). */
    public static final Datatype LONG2 = new Contiguous(2, (BasicDatatype)MPI.LONG, "MPI.LONG2");
    /** A pair of consecutive {@code float}, the value and its location, for {@link #MAXLOC} and {@link #MINLOC} (mpiJava 1.2 4.9). */
    public static final Datatype FLOAT2 = new Contiguous(2, (BasicDatatype)MPI.FLOAT, "MPI.FLOAT2");
    /** A pair of consecutive {@code double}, the value and its location, for {@link #MAXLOC} and {@link #MINLOC} (mpiJava 1.2 4.9). */
    public static final Datatype DOUBLE2 = new Contiguous(2, (BasicDatatype)MPI.DOUBLE, "MPI.DOUBLE2");

    /* REDUCE OPERATIONS */
    /** Reduction: maximum. */
    public static final Op MAX = Max.getInstance();
    /** Reduction: minimum. */
    public static final Op MIN = Min.getInstance();
    /** Reduction: sum. */
    public static final Op SUM = Sum.getInstance();
    /** Reduction: product. */
    public static final Op PROD = Prod.getInstance();
    /** Reduction: logical AND. */
    public static final Op LAND = Land.getInstance();
    /** Reduction: bitwise AND. */
    public static final Op BAND = Band.getInstance();
    /** Reduction: logical OR. */
    public static final Op LOR = Lor.getInstance();
    /** Reduction: bitwise OR. */
    public static final Op BOR = Bor.getInstance();
    /** Reduction: logical exclusive OR. */
    public static final Op LXOR = Lxor.getInstance();
    /** Reduction: bitwise exclusive OR. */
    public static final Op BXOR = Bxor.getInstance();
    /** Reduction: minimum and the location of the minimum, on pairs such as {@link #INT2}. */
    public static final Op MINLOC = Minloc.getInstance();
    /** Reduction: maximum and the location of the maximum, on pairs such as {@link #INT2}. */
    public static final Op MAXLOC = Maxloc.getInstance();

    /* RESULTS OF THE COMPARE OPERATIONS */
    /** Result of a comparison: identical. The groups have the same members in the same order and, for communicators, the same context. */
    public static final int IDENT = 0;
    /** Result of a comparison: the same members, in a different order. */
    public static final int SIMILAR = 1;
    /** Result of a comparison: different. */
    public static final int UNEQUAL = 2;
    /** Result of a comparison of communicators: the same group, in a different context. */
    public static final int CONGRUENT = 3;

    /* PERMANENT KEY VALUES */
    /* The keys of the attributes of MPI_COMM_WORLD that mpiJava 1.2 (5.7) names, for Comm.Attr_get: they are int, as TAG_UB, HOST and IO in the class listing of mpiJava 1.2.
    They are not 0, so that an int that was never set is not taken for one of them. The attributes are stored under the keyvals below, like those of the user. */
    /** Key of the attribute of {@link #COMM_WORLD} with the upper bound for tag values, for {@code Attr_get}. Tags range from 0 to the value, which is 32767. */
    public static final int TAG_UB = 1;
    /* The value returned for MPI_HOST gets the
    rank of the host process in the group
    associated with MPI_COMM_WORLD.
    MPI_PROC_NULL is returned if there is no
    host. MPI does not specify what it means for
    a process to be a host, nor does it specify that
    a HOST exists. FastMPJ always sets the value of MPI_HOST to MPI_PROC_NULL.
     */
    /**
     * Key of the attribute of {@link #COMM_WORLD} with the rank of the host process, for {@code Attr_get}. FastMPJ has no host: the value is {@link #PROC_NULL}.
     */
    public static final int HOST = 2;
    /** Key of the attribute of {@link #COMM_WORLD} with the rank of a process that can do input and output, for {@code Attr_get}. Every process of FastMPJ can do input and output, so the value is {@link #ANY_SOURCE}. */
    public static final int IO = 3;
    /**
     * Key of the attribute of {@link #COMM_WORLD} that tells whether the clocks of all the processes are synchronized, for {@code Attr_get}. The value is {@code Boolean.FALSE}.
     */
    public static final int WTIME_IS_GLOBAL = 4;
    static final Keyval TAG_UB_KEYVAL = MPI.Comm_create_keyval();
    static final Keyval HOST_KEYVAL = MPI.Comm_create_keyval();
    static final Keyval IO_KEYVAL = MPI.Comm_create_keyval();
    static final Keyval WTIME_IS_GLOBAL_KEYVAL = MPI.Comm_create_keyval();
    /**
     * Key of the attribute of {@link #COMM_WORLD} with the total number of processes that are expected.
     */
    public static final Keyval UNIVERSE_SIZE = MPI.Comm_create_keyval();

    /*
     * MPI_THREAD_SINGLE
     * Only one thread will execute.
     */
    /** Level of thread support: only one thread executes. */
    public static final int THREAD_SINGLE     = Device.THREAD_SINGLE;
    /*
     * MPI_THREAD_FUNNELED
     * The process may be multi-threaded, but only the thread that called
     * MPI.Init_thread will make MPI library calls (all MPI calls are funneled
     * to the main thread).
     */
    /**
     * Level of thread support: the process may have several threads, but only the one that initialized MPI calls it.
     */
    public static final int THREAD_FUNNELED   = Device.THREAD_FUNNELED;
    /*
     * MPI_THREAD_SERIALIZED
     * The process may be multi-threaded, and multiple threads may make MPI
     * library calls, but only one at a time: MPI calls are not made concurrently
     * from two distinct threads (all MPI calls are serialized).
     */
    /** Level of thread support: several threads may call MPI, but not at the same time. */
    public static final int THREAD_SERIALIZED = Device.THREAD_SERIALIZED;
    /*
     * MPI_THREAD_MULTIPLE
     * The process may be multi-threaded, and multiple threads may make MPI
     * library calls, with no restrictions.
     */
    /** Level of thread support: several threads may call MPI, with no restriction. */
    public static final int THREAD_MULTIPLE   = Device.THREAD_MULTIPLE;

    /* Level of thread support by default */
    private static int thread_level = MPI.THREAD_SINGLE;

    /* TYPES OF TOPOLOGIES */
    /** Type of a graph topology. */
    public static final int GRAPH = 1;
    /** Type of a Cartesian topology. */
    public static final int CART = 2;

    /* PREDEFINED CONSTANTS */
    /**
     * Value that means that something is undefined, such as the rank of a process that is not in a group.
     */
    public static final int UNDEFINED = -1;
    /** Wild card for the source of a receive or a probe: a message from any process matches. */
    public static final int ANY_SOURCE = Device.ANY_SOURCE;
    /** Wild card for the tag of a receive or a probe: a message with any tag matches. */
    public static final int ANY_TAG = Device.ANY_TAG;
    /** The null process: a send to it, or a receive from it, completes at once and moves no data. */
    public static final int PROC_NULL = -3;

    /** An empty status, as the completion operations give for a request that is not active; they return a new object each time, not this one. */
    public static final Status EMPTY_STATUS = new Status();
    /** The null request, which is the value of a request that has completed and been freed. */
    public static final Request REQUEST_NULL = new Request();

    /* COMMUNICATORS */
    /** The communicator of all the processes of the job; it exists after {@link #Init(String[])}. */
    public static Intracomm COMM_WORLD = null;
    /** The communicator of the calling process alone; it exists after {@link #Init(String[])}. */
    public static Comm COMM_SELF = null;
    /** The null communicator, which is the value of a communicator that has been freed. */
    public static Comm COMM_NULL = null;

    /* GROUPS */
    /** The null group, which is the value of a group that has been freed. */
    public static final Group GROUP_NULL = new Group(Group.NULL);
    /** The group with no members. */
    public static final Group GROUP_EMPTY = new Group(Group.EMPTY);

    /* ERROR HANDLERS */
    /** Error handler that prints the error and aborts the job. The default is {@link #ERRORS_RETURN}. */
    public static final Errhandler ERRORS_ARE_FATAL = new Errhandler(Errhandler.FATAL);
    /** Error handler that throws the exception to the caller. It is the default of a communicator. */
    public static final Errhandler ERRORS_RETURN = new Errhandler(Errhandler.RETURN);

    /** Number of processors that the Java virtual machine can use. */
    public static final int NUM_OF_PROCESSORS = Runtime.getRuntime().availableProcessors();

    private MPI()
    {}

    /**
     * Return the version number of MPI.
     * <p>
     * Java binding of the MPI operation {@code MPI_GET_VERSION}.
     * <p>
     * The "version" will be represented by two separate integers in the returned
     * array, for the version (int[0]) and subversion (int[1]).
     *
     * @return array with the version of MPI (int[0]) and the subversion (int[1])
     */
    public static int[] Get_version() throws MPIException
    {
        int[] version = new int[2];
        version[0] = MPI.VERSION;
        version[1] = MPI.SUBVERSION;
        return version;
    }

    /**
     * Initialize the MPI execution environment.
     * <p>
     * Java binding of the MPI operation {@code MPI_INIT}.
     *
     * <p>
     * The process must have been started by {@code fmpjrun} or {@code fmpjexec}, which tell it its rank, the
     * number of processes and the device. Started in any other way (for example with plain {@code java}), this
     * method throws {@link MPIErrOther}. Those commands also give the process the installation directory
     * ({@code -Dfmpj.home}, taken from {@code FMPJ_HOME}), where the core looks for the {@code conf} directory with
     * {@code collectives.properties} and the properties of the device; a file that is not there falls back to the
     * defaults packaged in the jars. A mistake in {@code collectives.properties} is reported by this method.
     *
     * @param argv arguments to {@code main} method.
     * @return the arguments, as received
     */
    public static String[] Init(String[] argv) throws MPIException
    {
        ProcessID pids[];

        // MPI-1.3 7.5: Init after Finalize is erroneous, and the library cannot be started again
        if(finalized)
            throw new MPIErrOther("Error in MPI.Init() method: MPI has already been finalized");

        if(initialized)
            throw new MPIErrOther("Error in MPI.Init() method: MPI has already been initialized");

        // A mistake in collectives.properties stops the process here, before the device has been started
        CollectiveConfig.load();

        try
        {
            device = Device.getDevice();

            if(device == null)
                throw new MPIErrOther("Error in MPI.Init() method: xxdev.Device initialization failed");

            /* Check if we have to do some CPU binding */
            MPIUtil.CPUBinding(device);

            /* Initialize the device */
            pids = device.init(argv);
        }
        catch (XxDevException e)
        {
            throw MPIException.of(e);
        }

        //COMM_WORLD
        ProcessID myPID = device.id();
        COMM_WORLD = new Intracomm(device, new Group(pids, myPID.getRank()), COMM_WORLD_CONTEXT);
        COMM_WORLD.Set_name("MPI.COMM_WORLD");
        COMM_WORLD.Set_attr(MPI.TAG_UB_KEYVAL, MPI.MAX_TAG_VALUE);
        COMM_WORLD.Set_attr(MPI.HOST_KEYVAL, MPI.PROC_NULL);
        // Every process can do the standard I/O of Java, so MPI-1.3 7.1.2 asks for MPI_ANY_SOURCE
        COMM_WORLD.Set_attr(MPI.IO_KEYVAL, Integer.valueOf(MPI.ANY_SOURCE));
        COMM_WORLD.Set_attr(MPI.WTIME_IS_GLOBAL_KEYVAL, Boolean.FALSE);
        COMM_WORLD.Set_attr(MPI.UNIVERSE_SIZE, Integer.valueOf(COMM_WORLD.Size()));

        /* Check if we have to do print the CPU binding */
        MPIUtil.showCPUBinding();

        //COMM_NULL
        COMM_NULL = new Intracomm();
        COMM_NULL.Set_name("MPI.COMM_NULL");

        //COMM_SELF
        ProcessID mypids[] = new ProcessID[1];
        mypids[0] = myPID;
        COMM_SELF = new Intracomm(device, new Group(mypids, 0), COMM_SELF_CONTEXT);
        COMM_SELF.Set_name("MPI.COMM_SELF");

        initialized = true;
        mainThread = Thread.currentThread();
        thread_level = device.getThreadLevelSupport();

        return argv;
    }

    /**
     * Initialize the MPI execution environment.
     * <p>
     * Java binding of the MPI operation {@code MPI_INIT_THREAD}.
     *
     * @param argv arguments to {@code main} method.
     * @param required Level of desired thread support
     * @return Level of provided thread support
     */
    public static int Init_thread(String[] argv,int required) throws MPIException
    {
        if(required != MPI.THREAD_SINGLE && required != MPI.THREAD_FUNNELED &
                required != MPI.THREAD_SERIALIZED & required != MPI.THREAD_MULTIPLE)
            throw new MPIErrArg("Error in MPI.Init_thread() method: Invalid level of required thread support");

        MPI.Init(argv);

        return MPI.thread_level;
    }

    /**
     * Returns a boolean indicating whether this thread called MPI.INIT or
     * MPI.INIT_THREAD.
     * <p>
     * Java binding of the MPI operation {@code MPI_IS_THREAD_MAIN}.
     * <p>
     * This method can be called by a thread to find out whether it is the main
     * thread (the thread that called MPI.INIT or MPI.INIT_THREAD).
     *
     * @return {@code true} if the calling thread is the main thread, {@code false} otherwise
     */
    public static boolean Is_thread_main()
    {
        return mainThread == Thread.currentThread();
    }

    /**
     * Returns the level of thread support provided by the MPI library and
     * the underlying device selected.
     * <p>
     * Java binding of the MPI operation {@code MPI_QUERY_THREAD}.
     *
     * @return Level of thread support provided by the MPI library (integer)
     */
    public static int queryThread()
    {
        return MPI.thread_level;
    }

    /**
     * Terminates MPI execution environment.
     * <p>
     * Java binding of the MPI operation {@code MPI_FINALIZE}.
     */
    public static void Finalize() throws MPIException
    {
        if(finalized)
            throw new MPIErrOther("Error in MPI.Finalize() method: MPI has already been finalized");

        if(!initialized)
            throw new MPIErrOther("Error in MPI.Finalize() method: MPI has not already been initialized");

        try
        {
            /* Barrier */
            MPI.COMM_WORLD.Barrier();
            /* Shutdown the device */
            device.finish();
        }
        catch (XxDevException e)
        {
            throw MPIException.of(e);
        }
        finalized = true;
    }

    /**
     *
     * Attaches a user-provided buffer for sending.
     * <p>
     * Java binding of the MPI operation {@code MPI_BUFFER_ATTACH}.
     * <p>
     * Provides to MPI a buffer in user's memory to be used for buffering
     * outgoing messages. The buffer is used only by messages sent in buffered mode.
     * Only one buffer can be attached to a process at a time.
     *
     * @param buffer BufferMPI object
     */
    public static void Buffer_attach(BufferMPI buffer) throws MPIException
    {
        if(buffer == null)
            throw new MPIErrBuffer("Error in MPI.Buffer_attach() method: the buffer is null.");

        if(MPI.buffer != null)
            throw new MPIErrBuffer("Error in MPI.Buffer_attach() method: a buffer is attached already, and only one can be attached at a time.");

        MPI.buffer = buffer;
    }

    /**
     * Attaches a user-provided buffer for sending.
     * <p>
     * Java binding of the MPI operation {@code MPI_BUFFER_ATTACH}.
     * <p>
     * Provides to MPI a buffer in user's memory to be used for buffering outgoing messages, whatever the datatype of the messages.
     * Its size in bytes is the space for the messages that have been sent in buffered mode and have not been delivered yet;
     * a message takes the number of bytes that {@code Pack_size} returns for it. If there is not enough room for a message,
     * the buffered send throws an {@code MPIException}. Only one buffer can be attached to a process at a time.
     *
     * @param buffer buffer array
     */
    public static void Buffer_attach(byte[] buffer) throws MPIException
    {
        if(buffer == null)
            throw new MPIErrBuffer("Error in MPI.Buffer_attach() method: the buffer is null.");

        Buffer_attach(new BufferMPI(buffer));
    }

    static BufferMPI getBuffer()
    {
        return MPI.buffer;
    }

    /**
     * Detach the buffer currently associated with MPI and return it.
     * <p>
     * Java binding of the MPI operation {@code MPI_BUFFER_DETACH}.
     * <p>
     * It blocks until every message that is in the buffer has been delivered.
     *
     * @return the buffer array that was attached with {@code Buffer_attach(byte[])}, or {@code null} if no buffer is attached or the attached buffer is a {@code BufferMPI}
     */
    public static byte[] Buffer_detach() throws MPIException
    {
        BufferMPI detached = MPI.buffer;

        if(detached == null)
            return null;

        try
        {
            /* The buffer is detached when every buffered send has been delivered (MPI-1.3 3.6) */
            detached.drain();

            return detached.isBytes() ? (byte[]) detached.getArray() : null;
        }
        finally
        {
            detached.free();
            MPI.buffer = null;
        }
    }

    /**
     * Returns the name of the processor on which it is called.
     * <p>
     * Java binding of the MPI operation {@code MPI_GET_PROCESSOR_NAME}.
     *
     * @return A unique specifier for the actual node.
     */
    public static String Get_processor_name() throws MPIException
    {
        try
        {
            return java.net.InetAddress.getLocalHost().getHostName();
        }
        catch (java.net.UnknownHostException e)
        {
            throw new MPIErrOther(e);
        }
    }

    /**
     * Returns wallclock time.
     * <p>
     * Java binding of the MPI operation {@code MPI_WTIME}.
     * <p>
     * If the attribute MPI.WTIME_IS_GLOBAL is defined and true, then the value is
     * synchronized across all processes in MPI.COMM_WORLD.
     *
     * @return elapsed wallclock time in seconds since some time in the past
     */
    public static double Wtime()
    {
        return (System.nanoTime()/MPI.TENTO9);
    }

    /**
     * Returns the resolution of MPI.Wtime.
     * <p>
     * Java binding of the MPI operation {@code MPI_WTICK}.
     *
     * @return resolution of {@code MPI.Wtime} in seconds.
     */
    public static double Wtick()
    {
        double time = 0.0;
        double newTime = 0.0;
        double smaller = Double.MAX_VALUE;

        for (int i = 0; i < MPI.WTICK_ITERS; i++)
        {
            time = MPI.Wtime();
            newTime = MPI.Wtime();

            if(newTime - time > 0.0)
                smaller = Math.min(smaller, (newTime - time));
        }
        return smaller;
    }

    /**
     * Indicates whether MPI.Init has been called.
     * <p>
     * Java binding of the MPI operation {@code MPI_INITIALIZED}.
     * <p>
     * This routine may be used to determine whether MPI.INIT has been called.
     * It is one of the few routines that may be called before {@code MPI.Init} (MPI-1.3 7.5), with {@code Get_version}.
     * Whether MPI.FINALIZE has been called does not affect it: it keeps returning {@code true} after
     * {@code Finalize} (MPI-1.3 7.5).
     *
     * @return {@code true} if {@code Init} has been called, {@code false} otherwise.
     */
    public static boolean Initialized()
    {
        return initialized;
    }

    /**
     * Indicates whether MPI.Finalize has been called.
     * <p>
     * Java binding of the MPI operation {@code MPI_FINALIZED}.
     * <p>
     * This routine returns true if MPI.FINALIZE has completed. It is legal to call
     * MPI.FINALIZED before MPI.INIT and after MPI.FINALIZE.
     *
     * @return {@code true} if {@code Finalize} has been called, {@code false} otherwise.
     */
    public static boolean Finalized()
    {
        return finalized;
    }

    /**
     * Create a new attribute key.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_CREATE_KEYVAL}.
     *
     * @return key value for future access
     */
    public static Keyval Comm_create_keyval()
    {
        return Keyval.createKey();
    }

    /**
     * Frees an attribute key for communicators.
     * <p>
     * Java binding of the MPI operation {@code MPI_COMM_FREE_KEYVAL}.
     *
     * @param key key value
     */
    public static void Comm_free_keyval(Keyval key)
    {
        key.free();
    }
}
