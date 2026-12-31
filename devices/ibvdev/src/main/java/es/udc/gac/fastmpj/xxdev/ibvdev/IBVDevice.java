package es.udc.gac.fastmpj.xxdev.ibvdev;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;

/**
 * Device for InfiniBand, iWARP and RoCE networks, over IBVX (a C library over libibverbs and librdmacm; see {@code docs/ibvx.md}). It needs an
 * RDMA device on every node, the native libraries {@code libibvx} and {@code libibvdev} in {@code $FMPJ_HOME/lib}, and a {@code memlock} limit that
 * allows the memory that IBVX registers.
 * <p>
 * Messages up to the rendezvous threshold ({@code psl}) are sent eager, from a buffer of the sender to one of the receiver; larger ones with the
 * rendezvous protocol and RDMA writes. A process that receives messages that nobody has asked for does not stop the senders: IBVX copies them out of
 * its receive pool when the pool is running out (they use memory of the process until they are received). The memory that the pools use is set with
 * {@code IBVX_MEMORY_BUDGET} and the other settings of {@code etc/ibvx.conf}.
 * <p>
 * A probe of a message of objects gives its number of objects, as in niodev and smdev. The non-blocking operations copy the data of
 * a send when it is posted, except an eager send to another process, which IBVX copies before it returns.
 */
public class IBVDevice extends Device
{
    /**
     * The range of the protocol switch limit that IBVX can use as its rendezvous threshold (IBVX_RNDV_THRESHOLD_MIN and IBVX_RNDV_THRESHOLD_MAX in
     * native/ibvx/src/ibvx_priv.h; IBVDeviceLimitsTest checks that they are the same). A message of the rendezvous protocol has to fit in a buffer of the size
     * of the threshold plus the header, and the memory that the pools of buffers register grows with it. {@code rendezvousThreshold} has to be the value that
     * IBVX uses, because {@link #copiesNonBlockingSend} tells the collectives which protocol a message goes with.
     */
    static final int RNDV_THRESHOLD_MIN = 24;
    static final int RNDV_THRESHOLD_MAX = 262144;

    /** The protocol switch limit when the user does not choose one */
    static final int DEFAULT_PSL = 64*1024;

    private static ProcessID[] pids;
    private static Integer myRank;
    private static volatile int rendezvousThreshold = Integer.MAX_VALUE;
    /** The receives of objects that have not completed, in the order in which they were posted (see {@link #progressObjectReceives}) */
    private static final Queue<IBVRecvRequest> objectReceives = new ConcurrentLinkedQueue<>();

    static
    {
        System.loadLibrary("ibvx");
        System.loadLibrary("ibvdev");
        nativeDeviceInit();
    }

    static ProcessID[] getPids()
    {
        return pids;
    }

    public static Device createDevice()
    {
        IBVDevice device = new IBVDevice();
        device.setDeviceName("ibvdev");
        return device;
    }

    @Override
    public ProcessID[] init(String[] args) throws XxDevException
    {
        myRank = DeviceUtil.getRank();
        pids = DeviceUtil.getPIDs();
        Integer nprocs = DeviceUtil.getNprocs();
        Integer psl = DeviceUtil.getPsl(DEFAULT_PSL, RNDV_THRESHOLD_MIN, RNDV_THRESHOLD_MAX);
        rendezvousThreshold = psl;
        Integer port = DeviceUtil.getPort();
        File machinesIBVX = new File(DeviceUtil.getMachineFile());

        nativeInit(myRank.toString(),nprocs.toString(),machinesIBVX.getAbsolutePath(),psl.toString(),port.toString(),IBVCollectors.memoryIsFreedOnlyInCollections());

        return pids;
    }

    @Override
    public ProcessID id()
    {
        return pids[myRank];
    }

    @Override
    public void finish() throws XxDevException
    {
        nativeFinish();
    }

    @Override
    public Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        IBVSendRequest sendRequest = new IBVSendRequest(myRank,tag);
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE) 		nativeIsendByte((byte [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeIsendInteger((int [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) 	nativeIsendDouble((double [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.FLOAT_TYPE)  	nativeIsendFloat((float [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.LONG_TYPE)   	nativeIsendLong((long [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.SHORT_TYPE)  	nativeIsendShort((short [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE) 	nativeIsendBoolean((boolean [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.CHAR_TYPE) 		nativeIsendCharacter((char [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            byte[] bytes = DeviceUtil.Serialize(buf, offset, count);
            int[] size = new int[1];
            size[0] = bytes.length;
            IBVSendRequest auxsendRequest = new IBVSendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+1024, 0, 1, auxsendRequest);
            sendRequest.setAuxRequest(auxsendRequest);
            nativeIsendObjects(bytes, rankDst, tag, context, count, sendRequest);

            if(rankDst == myRank)
                progressObjectReceives();
        }

        return sendRequest;
    }


    @Override
    public void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE)		nativeSendByte((byte [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeSendInteger((int [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.DOUBLE_TYPE)	nativeSendDouble((double [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.FLOAT_TYPE)		nativeSendFloat((float [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.LONG_TYPE)		nativeSendLong((long [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.SHORT_TYPE)		nativeSendShort((short [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE)	nativeSendBoolean((boolean [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.CHAR_TYPE)		nativeSendCharacter((char [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            byte[] bytes = DeviceUtil.Serialize(buf, offset, count);
            int[] size = new int[1];
            size[0] = bytes.length;
            nativeSendInteger(size, rankDst, tag, context+1024, 0, 1);
            IBVSendRequest dataRequest = new IBVSendRequest(myRank,tag);
            nativeIsendObjects(bytes, rankDst, tag, context, count, dataRequest);

            if(rankDst == myRank)
                progressObjectReceives();

            dataRequest.iwait();
        }
    }

    @Override
    public Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        IBVSendRequest sendRequest = new IBVSendRequest(myRank,tag);
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE) 		nativeIssendByte((byte [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeIssendInteger((int [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) 	nativeIssendDouble((double [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.FLOAT_TYPE)  	nativeIssendFloat((float [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.LONG_TYPE)   	nativeIssendLong((long [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.SHORT_TYPE)  	nativeIssendShort((short [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE) 	nativeIssendBoolean((boolean [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.CHAR_TYPE) 		nativeIssendCharacter((char [])buf, rankDst, tag, context, offset, count, sendRequest);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            byte[] bytes = DeviceUtil.Serialize(buf, offset, count);
            int[] size = new int[1];
            size[0] = bytes.length;
            IBVSendRequest auxsendRequest = new IBVSendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+1024, 0, 1, auxsendRequest);
            sendRequest.setAuxRequest(auxsendRequest);
            nativeIssendObjects(bytes, rankDst, tag, context, count, sendRequest);

            if(rankDst == myRank)
                progressObjectReceives();
        }

        return sendRequest;
    }

    @Override
    public void ssend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE)		nativeSsendByte((byte [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeSsendInteger((int [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.DOUBLE_TYPE)	nativeSsendDouble((double [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.FLOAT_TYPE)		nativeSsendFloat((float [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.LONG_TYPE)		nativeSsendLong((long [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.SHORT_TYPE)		nativeSsendShort((short [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE)	nativeSsendBoolean((boolean [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.CHAR_TYPE)		nativeSsendCharacter((char [])buf, rankDst, tag, context, offset, count);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            byte[] bytes = DeviceUtil.Serialize(buf, offset, count);
            int[] size = new int[1];
            size[0] = bytes.length;
            nativeSendInteger(size, rankDst, tag, context+1024, 0, 1);
            IBVSendRequest dataRequest = new IBVSendRequest(myRank,tag);
            nativeIssendObjects(bytes, rankDst, tag, context, count, dataRequest);

            if(rankDst == myRank)
                progressObjectReceives();

            dataRequest.iwait();
        }
    }


    @Override
    public Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context) throws XxDevException
    {
        Status status = new Status();
        int rankSrc = srcPID.getRank();
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE) 		nativeRecvByte((byte []) buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeRecvInteger((int []) buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) 	nativeRecvDouble((double [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.FLOAT_TYPE)  	nativeRecvFloat((float [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.LONG_TYPE)   	nativeRecvLong((long [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.SHORT_TYPE)  	nativeRecvShort((short [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE) 	nativeRecvBoolean((boolean [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.CHAR_TYPE) 		nativeRecvCharacter((char [])buf, rankSrc, tag, context, offset, count, status);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            Status auxStatus = new Status();
            int[] size = new int[1];
            nativeRecvInteger(size,rankSrc,tag,context+1024,0,1,auxStatus);
            byte[] bytes = new byte[size[0]];
            nativeRecvByte(bytes, auxStatus.getRank(), auxStatus.getTag(), context, 0, size[0], status);
            int room = count;
            boolean[] tooLong = new boolean[1];

            count = DeviceUtil.Deserialize(bytes, buf, offset, count, tooLong);

            if(tooLong[0])
                throw truncated(status.getRank(), status.getTag(), room);

            status.setNumObj(count);
        }

        status.getSource().setRank(status.getRank());
        return status;
    }

    static void forgetObjectReceive(IBVRecvRequest request)
    {
        objectReceives.remove(request);
    }

    /**
     * A message of objects is two messages (the size and the data) and a receive posts the receive of the data when its process waits or tests, once the
     * size has arrived. A process that sends objects to itself, with the receive posted before, and waits for its send before it waits for the receive,
     * would wait for ever: IBVX completes a send to the same process only when a receive that matches it is posted. So the send posts the receive of the
     * data of the receives that are ready, in the order in which they were posted, which keeps the order of the messages. The same holds for a send to
     * another process whose data need the rendezvous protocol: the receiver posts the receive of the data only when it waits for that receive, so a
     * process that waits for its send (see {@link IBVSendRequest}) lets the receives of objects that it has posted go on, and so does a test.
     */
    static void progressObjectReceives()
    {
        for(IBVRecvRequest request : objectReceives)
            request.postDataIfSizeArrived();
    }

    /** Whether this process has receives of objects whose data are not posted yet (see {@link #progressObjectReceives}) */
    static boolean hasObjectReceives()
    {
        return !objectReceives.isEmpty();
    }

    /** The native code checks the primitive types, but a message of objects is as long as its bytes, so the objects are counted when they are read. */
    static XxDevTruncateException truncated(int source, int tag, int room)
    {
        return new XxDevTruncateException("Rank "+myRank+": message truncated: the message from rank <"+source+"> with tag <"+tag+"> has more than <"+room+"> objects, "
                + "but the receive has room for <"+room+"> elements");
    }

    @Override
    public Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status) throws XxDevException
    {
        IBVRecvRequest recvRequest = new IBVRecvRequest();
        int rankSrc = srcPID.getRank();
        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        if 		(datatype == DeviceUtil.BYTE_TYPE) 		nativeIrecvByte((byte []) buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.INTEGER_TYPE)	nativeIrecvInteger((int []) buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) 	nativeIrecvDouble((double [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.FLOAT_TYPE)  	nativeIrecvFloat((float [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.LONG_TYPE)   	nativeIrecvLong((long [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.SHORT_TYPE) 	nativeIrecvShort((short [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.BOOLEAN_TYPE) 	nativeIrecvBoolean((boolean [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.CHAR_TYPE) 		nativeIrecvCharacter((char [])buf, rankSrc, tag, context, offset, count, recvRequest);
        else if (datatype == DeviceUtil.OBJECT_TYPE)
        {
            IBVRecvRequest auxRequest = new IBVRecvRequest();
            ByteBuffer bb = ByteBuffer.allocateDirect(4);
            bb.order(ByteOrder.nativeOrder());
            recvRequest.setSize(bb.asIntBuffer());
            nativeIrecvDirect(bb,rankSrc,tag,context+1024,4,auxRequest);
            recvRequest.setAuxRequest(auxRequest);
            recvRequest.setObj(buf);
            recvRequest.setCount(count);
            recvRequest.setOffset(offset);
            recvRequest.setContext(context);
            objectReceives.add(recvRequest);
        }

        // A message that had already arrived has been received inside the native call: the request is complete
        if (recvRequest.waitcalled == 1)
            recvRequest.getStatus().getSource().setRank(recvRequest.getStatus().getRank());

        if (status != null)
            status = recvRequest.getStatus();

        return recvRequest;
    }

    @Override
    public Status probe(ProcessID srcPID,int tag,int context) throws XxDevException
    {
        Status status = new Status();
        int rankSrc = srcPID.getRank();

        nativeProbe(rankSrc,tag,context,status);

        status.getSource().setRank(status.getRank());
        return status;
    }

    @Override
    public Status iprobe(ProcessID srcPID,int tag,int context) throws XxDevException
    {
        Status status = new Status();
        int rankSrc = srcPID.getRank();
        int isCompleted = 0;

        isCompleted = nativeIprobe(rankSrc,tag,context,status);

        if(isCompleted == 1)
        {
            status.getSource().setRank(status.getRank());
            return status;
        }
        return null;
    }

    @Override
    public int getThreadLevelSupport() throws XxDevException
    {
        return Device.THREAD_FUNNELED;
    }

    /**
     * An eager send to another process is copied by ibvx itself before the call returns, so only a message that needs the rendezvous protocol
     * (above the protocol switch limit, which becomes {@code IBVX_RNDV_THRESHOLD}) is copied by the device (native/ibvdev)
     */
    @Override
    public boolean copiesNonBlockingSend(int bytes)
    {
        return !IBVProtocol.isEager(bytes, rendezvousThreshold);
    }

    /**
     * A blocking send of an eager message (up to the threshold, see {@link IBVProtocol}) copies the data to a registered buffer, posts the send and
     * returns at once; it never waits for the receive. It only waits for a free buffer or a free work request of the queue pair, which the network frees
     * without the receiver taking part, and the receiver has buffers posted for each sender (it copies the messages that nobody has asked for out of them
     * when they run out, see {@code DrainUnexpected} in native/ibvx/src/ibvx.c). Above the threshold the send waits for the receive.
     */
    @Override
    public boolean sendCompletesBeforeReceive(int bytes)
    {
        return IBVProtocol.isEager(bytes, rendezvousThreshold);
    }

    //Send
    private native void nativeSendByte(byte buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendDouble(double buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendFloat(float buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendLong(long buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendShort(short buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count);

    //Ssend
    private native void nativeSsendByte(byte buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendDouble(double buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendFloat(float buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendLong(long buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendShort(short buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count);
    private native void nativeSsendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count);

    //Isend
    private native void nativeIsendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendLong(long buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendShort(short buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIsendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);

    //Issend
    private native void nativeIssendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendLong(long buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendShort(short buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);
    private native void nativeIssendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, IBVSendRequest req);

    //Irecv
    private native void nativeIrecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvInteger(int buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvDouble(double buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvFloat(float buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvLong(long buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvShort(short buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvBoolean(boolean buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvCharacter(char buf[], int rankSrc, int tag, int context, int offset, int count, IBVRecvRequest req);
    private native void nativeIrecvDirect(Object buf, int rankSrc, int tag, int context, int length, IBVRecvRequest req);

    //Recv
    private native void nativeRecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvInteger(int buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvDouble(double buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvFloat(float buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvLong(long buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvShort(short buf[], int rankSrc, int tag, int context, int offset, int len, Status status);
    private native void nativeRecvBoolean(boolean buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvCharacter(char buf[], int rankSrc, int tag, int context, int offset, int count, Status status);

    /* The data of a message of serialized objects, with their number (it is what a probe tells) */
    private native void nativeIsendObjects(byte buf[], int rankDst, int tag, int context, int objects, IBVSendRequest req);
    private native void nativeIssendObjects(byte buf[], int rankDst, int tag, int context, int objects, IBVSendRequest req);
    private native void nativeProbe(int rankSrc, int tag, int context, Status status);
    private native int nativeIprobe(int rankSrc, int tag, int context, Status status);
    private native void nativeInit(String rank, String nprocs, String machinesFile, String psl, String port, boolean onlyInCollections);
    private native void nativeFinish();

    private static native void nativeDeviceInit();
}
