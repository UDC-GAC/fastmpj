package es.udc.gac.fastmpj.xxdev;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

public abstract class Device
{
    private String deviceName;

    /**
     * A wild-card that can be used with the recv methods.
     */
    public static final int ANY_SOURCE = -2;

    /**
     * A wild-card for ANY_PID at xxdev level. It is a {@link es.udc.gac.fastmpj.xxdev.ProcessID
     * es.udc.gac.fastmpj.xxdev.ProcessID} object with rank set to ANY_SOURCE
     */
    public static final ProcessID ANY_PID = new ProcessID(Device.ANY_SOURCE);

    /**
     * A wild-card that can be used with the recv method to receive the
     * message from any source within the communicator.
     */
    public static final int ANY_TAG = -2;

    /*
     * MPI_THREAD_SINGLE
     */
    public static final int THREAD_SINGLE     = 1;
    /*
     * MPI_THREAD_FUNNELED
     */
    public static final int THREAD_FUNNELED   = 2;
    /*
     * MPI_THREAD_SERIALIZED
     */
    public static final int THREAD_SERIALIZED = 3;
    /*
     * MPI_THREAD_MULTIPLE
     */
    public static final int THREAD_MULTIPLE   = 4;

    /**
     * This method returns an instance of xxdev specified by the argument.
     * @param dev The name of the xxdev Device. The name
     *            of the device is provided to xxdev by the FastMPJ runtime.
     * @return Device An instance of an implementation of the device.
     * @throws XxDevException If there is no corresponding device to the string
     *                       argument provided to this method
     */
    public static Device newInstance(String dev) throws XxDevException
    {
        // The loader of this class is the one of the rank: smdev gives each rank its own, with the jar of the device
        List<String> available = new ArrayList<>();

        for (DeviceProvider provider : ServiceLoader.load(DeviceProvider.class, Device.class.getClassLoader()))
        {
            if (provider.name().equals(dev))
                return provider.create();

            available.add(provider.name());
        }

        throw new XxDevException("xxdev.Device <"+dev+"> not found! Available devices: "+(available.isEmpty() ? "none (is the jar of the device in the class path?)" : available));
    }

    /**
     * This method returns an instance of xxdev specified by the -Dxxdev.dev property.
     * @return Device An instance of an implementation of the device.
     * @throws XxDevException If the -Dxxdev.dev property does not exist or if there is
     * 		no corresponding device to the string value provided by this property
     */
    public static Device getDevice() throws XxDevException
    {
        return Device.newInstance(DeviceUtil.getDeviceName());
    }

    /**
     * Initialize the xxdev device. Specific implementations perform
     * initialization of the device in this method.
     * @param args Argument array.
     * @return es.udc.gac.fastmpj.xxdev.ProcessID[] An array with length equal to total number
     * of processes, and each ProcessID element representing a process.
     * @throws XxDevException If there is an error initializing the device
     */
    public abstract ProcessID[] init(String[] args) throws XxDevException;

    /**
     * This method returns the id of the current process
     * @return es.udc.gac.fastmpj.xxdev.ProcessID ProcessID of the current process.
     */
    public abstract ProcessID id();

    /**
     * This method shutdowns the device.
     */
    public abstract void finish() throws XxDevException;

    /**
     * Tells the device that the processes of {@code members} are going to communicate in a context. It is collective over those processes:
     * each of them calls it, in the same order, before the first message of the context, and {@link #freeContext(int)} when the context
     * is no longer used (a communicator calls them for its contexts). A message of a context is only seen by the receives and probes of
     * the same context, also with the wild-cards {@link #ANY_SOURCE} and {@link #ANY_TAG}.
     * <p>
     * The devices that keep the contexts apart by themselves do nothing, which is what this method does. mpidev needs it: it makes a
     * communicator of MPI for each context, and the creation of a communicator is collective.
     */
    public void createContext(int context, ProcessID[] members) throws XxDevException
    {
    }

    /**
     * Tells the device that a context created by {@link #createContext(int, ProcessID[])} is no longer used. It is collective over the same
     * processes.
     */
    public void freeContext(int context) throws XxDevException
    {
    }

    /**
     * This method is the non-blocking send using standard-mode.
     * @param buf Object containing the data
     * @param destPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the destination process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context
     * @return es.udc.gac.fastmpj.xxdev.Request Request object that can be used to check the status and/or progress of the communication
     * @throws XxDevException If there is an exception. The specific exception depends on the device
     */
    public abstract Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException;

    /**
     * This method is the blocking send using standard-mode.
     * @param buf Object containing the data
     * @param destPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the destination process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context
     * @throws XxDevException If there is an exception. The specific exception depends on the device
     */
    public abstract void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException;

    /**
     * This method is the non-blocking send using synchronous-mode.
     * @param buf Object containing the data
     * @param destPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the destination process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @return es.udc.gac.fastmpj.xxdev.Request Request object that can be used to check the status
     *                        and/or progress of the communication.
     * @throws XxDevException If there is an exception. The specific exception
     *                        depends on the device.
     */
    public abstract Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException;

    /**
     * This method is the blocking send using synchronous-mode.
     * @param buf Object containing the data
     * @param destPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the destination process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @throws XxDevException If there is an exception. The specific exception
     *                       depends on the device.
     */
    public abstract void ssend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException;

    /**
     * This method is the blocking recv.
     * @param buf Object containing the data
     * @param srcPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the source process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @return es.udc.gac.fastmpj.xxdev.Status Status object that can be used to check the status
     *                        of the communication.
     * @throws XxDevException If there is an exception. The specific exception
     *                       depends on the device.
     */
    public abstract Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context) throws XxDevException;

    /**
     * This method is the non-blocking recv.
     * @param buf Object containing the data
     * @param srcPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the source process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @param status A {@link es.udc.gac.fastmpj.xxdev.Status es.udc.gac.fastmpj.xxdev.Status} object initialized
     *               at xxdev level.
     * @return es.udc.gac.fastmpj.xxdev.Request Request object that can be used to check the status
     *                        of the communication.
     * @throws XxDevException If there is an exception. The specific exception
     *                       depends on the device.
     */
    public abstract Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status) throws XxDevException;

    /**
     * This method is the blocking probe.
     * @param srcPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the source process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @return es.udc.gac.fastmpj.xxdev.Status Status object that can be used to check the status
     *                        of the communication.
     * @throws XxDevException If there is an exception. The specific exception
     *                       depends on the device.
     */
    public abstract Status probe(ProcessID srcPID, int tag,int context) throws XxDevException;

    /**
     * This method is the non-blocking probe.
     * @param srcPID {@link es.udc.gac.fastmpj.xxdev.ProcessID ProcessID} of the source process
     * @param tag An integer representing the tag (id) of the message
     * @param context An integer specifying context.
     * @return es.udc.gac.fastmpj.xxdev.Status Status object if the communication has completed or
     *                       null otherwise.
     * @throws XxDevException If there is an exception. The specific exception
     *                       depends on the device.
     */
    public abstract Status iprobe(ProcessID srcPID, int tag, int context) throws XxDevException;

    public abstract int getThreadLevelSupport() throws XxDevException;

    /**
     * Tells whether a non-blocking send of a message of this size copies its data. A device whose transport reads the memory of a send
     * after the call has returned cannot be given the array of Java, which the garbage collector may move, so it copies the data when
     * the send is posted. A blocking send uses the array during the call and copies nothing, so where this returns {@code true} it is
     * cheaper than a non-blocking one, and the collectives prefer it when their schedule allows. Where it returns {@code false} (the device
     * uses the array directly, or its library copies the data by itself before the call returns, as ibvx does with an eager message), the
     * overlap of several non-blocking sends is what pays. The default is {@code false}.
     *
     * @param bytes size of the message in bytes
     * @return {@code true} if a non-blocking send of that size copies the data
     */
    public boolean copiesNonBlockingSend(int bytes)
    {
        return false;
    }

    /**
     * Tells whether a blocking send of a message of this size returns even if the receiver has not posted the matching receive yet (the
     * message goes with its header and is kept by the device: the eager protocol). Where a send of that size can instead wait for its
     * receive (the rendezvous protocol, or a transport that does not buffer it), a schedule in which every process sends first and
     * receives afterwards can deadlock. The default is {@code false}, the safe answer.
     *
     * @param bytes size of the message in bytes
     * @return {@code true} if a blocking send of that size completes without a matching receive
     */
    public boolean sendCompletesBeforeReceive(int bytes)
    {
        return false;
    }

    protected void setDeviceName(String deviceName)
    {
        this.deviceName = deviceName;
    }

    public String getDeviceName()
    {
        return this.deviceName;
    }
}
