package es.udc.gac.fastmpj.xxdev.smdev.unshared;

import java.lang.System.Logger.Level;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.concurrent.BrokenBarrierException;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.smdev.SMDeviceUtils;
import es.udc.gac.fastmpj.xxdev.smdev.SMRequest;
import mpi.MPI;

public class SMDevice extends Device
{
    /**
     * The protocol switch limit when the user does not choose one. An eager message that arrives before its receive is copied twice, the first time to a new
     * array, and one of the rendezvous protocol once, so a limit of 64 KiB (the one of the devices that use a network) made most of the collectives slower.
     * With 4 KiB the messages of 6 to 8 KiB of Reduce and Allreduce are slower.
     */
    private static final int DEFAULT_PSL = 8*1024;

    int nthreads;
    static int myrank;

    private static final System.Logger LOG = System.getLogger(SMDevice.class.getName());

    public static Device createDevice()
    {
        SMDevice device = new SMDevice();
        device.setDeviceName("smdev");
        return device;
    }

    @Override
    public void finish() throws XxDevException {
        LOG.log(Level.DEBUG, () -> "Finishing smdev: rank=" + myrank);
        try {
            if(MPI.Initialized()){
                SMDeviceUtils.getBarrier().await();
                if(SMDevice.myrank==0){
                    SMDeviceUtils.finish();
                }
                SMDeviceUtils.getBarrier().await();
            }
        } catch (InterruptedException e) {
            throw new XxDevException("SMDevice: finish(): Interrupted Exception");
        } catch (BrokenBarrierException e) {
            throw new XxDevException("SMDevice: finish(): Broken Barrier Exception");
        }

    }

    @Override
    public ProcessID id() {
        return SMDeviceUtils.id(myrank);
    }

    @Override
    public ProcessID[] init(String[] args) throws XxDevException
    {
        SMDevice.myrank = DeviceUtil.getRank();
        this.nthreads = DeviceUtil.getNprocs();
        LOG.log(Level.DEBUG, () -> "Class path of the rank: rank=" + myrank + ", jvm=" + System.getProperty("java.class.path") + ", thread=" + threadClassPath());

        int psl = DeviceUtil.getPsl(DEFAULT_PSL);
        ProcessID[] pids = SMDeviceUtils.init(this.nthreads, SMDevice.myrank, psl);

        return pids;
    }

    /** The class path of the class loader of the thread of the rank, which smdev gives to each rank (it is not the one of the JVM). */
    private static String threadClassPath()
    {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();

        if(!(loader instanceof URLClassLoader))
            return "unknown";

        return Arrays.stream(((URLClassLoader) loader).getURLs()).map(URL::getPath).collect(Collectors.joining(java.io.File.pathSeparator));
    }

    @Override
    public Status iprobe(ProcessID srcPID, int tag, int context)
    throws XxDevException {
        return SMDeviceUtils.iprobe(srcPID,tag,context,myrank);
    }

    // The arguments are checked here, as the other devices do, and not in SMDeviceUtils: that class is
    // loaded once for all the ranks and cannot see DeviceUtil, which each rank loads on its own.
    @Override
    public Request irecv(Object buf, int offset, int count, ProcessID srcPID,
            int tag, int context, Status status) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);
        return SMDeviceUtils.irecv(buf,offset,count,srcPID,tag,context,myrank);
    }

    @Override
    public Request isend(Object buf, int offset, int count, ProcessID destPID,
            int tag, int context) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);
        return SMDeviceUtils.isend(buf,offset,count,destPID,tag,context,myrank, SMDeviceUtils.SEND );
    }

    @Override
    public Request issend(Object buf, int offset, int count, ProcessID destPID,
            int tag, int context) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);
        return SMDeviceUtils.isend(buf,offset,count,destPID,tag,context,myrank, SMDeviceUtils.SSEND);
    }

    @Override
    public Status probe(ProcessID srcPID, int tag, int context)
    throws XxDevException {
        Status status = null;
        SpinWait wait = new SpinWait();

        while(status ==null){
            status=SMDeviceUtils.iprobe(srcPID, tag, context, myrank);

            if(status == null)
                wait.pause();
        }
        return status;
    }

    @Override
    public Status recv(Object buf, int offset, int count, ProcessID srcPID,
            int tag, int context) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);
        SMRequest req = SMDeviceUtils.irecv(buf,offset,count,srcPID,tag,context,myrank);
        return req.iwait();
    }

    @Override
    public void send(Object buf, int offset, int count, ProcessID destPID,
            int tag, int context) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);

        SMRequest req = SMDeviceUtils.isend(buf,offset,count,destPID,tag,context,myrank, SMDeviceUtils.SEND);

        req.iwait();
    }

    @Override
    public void ssend(Object buf, int offset, int count, ProcessID destPID,
            int tag, int context) throws XxDevException {
        DeviceUtil.getDatatype(buf, offset, count);
        SMRequest req = SMDeviceUtils.isend(buf,offset,count,destPID,tag,context,myrank, SMDeviceUtils.SSEND);

        req.iwait();
    }

    @Override
    public int getThreadLevelSupport() throws XxDevException
    {
        return Device.THREAD_FUNNELED;
    }

    /**
     * An eager send (up to {@code psl} bytes) is a copy in memory that is complete at once; above that the send waits for the receive.
     */
    @Override
    public boolean sendCompletesBeforeReceive(int bytes)
    {
        return SMDeviceUtils.isEager(bytes);
    }
}
