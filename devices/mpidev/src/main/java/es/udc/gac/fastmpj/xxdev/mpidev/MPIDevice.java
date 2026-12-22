package es.udc.gac.fastmpj.xxdev.mpidev;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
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
 * The device that runs over a native MPI (it is built with Open MPI and works with the others). What comes from MPI, and differs from the
 * other devices:
 * <ul>
 * <li>Every context has to be created ({@link #createContext(int, ProcessID[])}) by the processes that use it before its first message:
 * each context is a communicator of MPI, and the creation of a communicator is collective.</li>
 * <li>The number of objects of a message that is probed is not known: {@link #probe} and {@link #iprobe} give 0 as the number of objects. The
 * size of a message of objects travels in another message, which MPI cannot read without receiving it.</li>
 * <li>The non-blocking operations copy the data (a send when it is posted, a receive when it completes), because MPI uses the memory after
 * the call has returned and the array of Java may be moved.</li>
 * <li>A message that is longer than the receive is an {@link XxDevException}, with the limits of Open MPI 5.0.7: it does not report it when
 * a process sends the message to itself and the receive was posted first, and it writes past the end of the buffer when the message comes
 * with the rendezvous protocol.</li>
 * </ul>
 */
public class MPIDevice extends Device
{
    private static ProcessID[] pids;
    private static int myRank;

    /**
     * A message of objects is two messages: the size of the bytes and the bytes. The size travels in the context that is this far from the
     * one of the message, so that a receive for any tag of the context of the bytes cannot take it. The contexts of the communicators
     * of mpi are far below. It is set when the MPI starts, from the tags that it accepts (see {@link MPITags}).
     */
    private static int auxContext;
    private static int tagUpperBound;

    /** The receives of objects that have not completed, in the order in which they were posted (see {@link #progressObjectReceives}) */
    private static final Queue<MPIRecvRequest> objectReceives = new ConcurrentLinkedQueue<>();
    private static int nprocs;

    static
    {
        System.loadLibrary("mpidev");
        nativeDeviceInit();
    }

    static ProcessID[] getPids()
    {
        return pids;
    }

    public static Device createDevice()
    {
        MPIDevice device = new MPIDevice();
        device.setDeviceName("mpidev");
        return device;
    }

    @Override
    public ProcessID[] init(String[] args) throws XxDevException
    {
        nativeInit();
        tagUpperBound = nativeTagUpperBound();
        auxContext = MPITags.auxContext(tagUpperBound);

        pids = new ProcessID[nprocs];

        for(int i=0;i<nprocs;i++)
            pids[i] = new ProcessID(i);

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
    public void createContext(int context, ProcessID[] members) throws XxDevException
    {
        int[] ranks = new int[members.length];

        for(int i = 0; i < ranks.length; i++)
            ranks[i] = members[i].getRank();

        Arrays.sort(ranks);

        for(int i = 1; i < ranks.length; i++)
            if(ranks[i] == ranks[i-1])
                throw new XxDevException("mpidev: the process "+ranks[i]+" is twice in the context "+context);

        MPITags.requireRoom(context, auxContext, tagUpperBound);
        nativeCreateContext(context, ranks);
        nativeCreateContext(context+auxContext, ranks);
    }

    @Override
    public void freeContext(int context) throws XxDevException
    {
        nativeFreeContext(context);
        nativeFreeContext(context+auxContext);
    }

    @Override
    public Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        MPISendRequest sendRequest = new MPISendRequest(myRank,tag);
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
            MPISendRequest auxsendRequest = new MPISendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+auxContext, 0, 1, auxsendRequest);

            if(rankDst == myRank)
                progressObjectReceives();

            nativeIsendByte(bytes, rankDst, tag, context, 0, size[0], sendRequest);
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
            nativeSendInteger(size, rankDst, tag, context+auxContext, 0, 1);

            if(rankDst == myRank)
                progressObjectReceives();

            if(hasObjectReceives())
            {
                // The blocking send of the data would not let the receives of objects of this process go on while it waits for its receive
                MPISendRequest dataRequest = new MPISendRequest(myRank,tag);
                nativeIsendByte(bytes, rankDst, tag, context, 0, size[0], dataRequest);
                dataRequest.iwait();
            }
            else
                nativeSendByte(bytes, rankDst, tag, context, 0, size[0]);
        }
    }

    @Override
    public Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();
        MPISendRequest sendRequest = new MPISendRequest(myRank,tag);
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
            MPISendRequest auxsendRequest = new MPISendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+auxContext, 0, 1, auxsendRequest);

            if(rankDst == myRank)
                progressObjectReceives();

            nativeIssendByte(bytes, rankDst, tag, context, 0, size[0], sendRequest);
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
            nativeSendInteger(size, rankDst, tag, context+auxContext, 0, 1);

            if(rankDst == myRank)
                progressObjectReceives();

            if(hasObjectReceives())
            {
                // As in send: the wait for the receive lets the receives of objects of this process go on
                MPISendRequest dataRequest = new MPISendRequest(myRank,tag);
                nativeIssendByte(bytes, rankDst, tag, context, 0, size[0], dataRequest);
                dataRequest.iwait();
            }
            else
                nativeSsendByte(bytes, rankDst, tag, context, 0, size[0]);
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
            nativeRecvInteger(size,rankSrc,tag,context+auxContext,0,1,auxStatus);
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

    static void forgetObjectReceive(MPIRecvRequest request)
    {
        objectReceives.remove(request);
    }

    /**
     * A message of objects is two messages (the size and the data) and a receive posts the receive of the data when its process waits or tests, once the
     * size has arrived. A process that sends objects to itself with a synchronous send, with the receive posted before, would wait for ever: MPI completes
     * a synchronous send only when a receive that matches it is posted. So the send posts the receive of the data of the receives that are ready, in the
     * order in which they were posted, which keeps the order of the messages. It is done between the size and the data, because the send of the data
     * of {@code send} and {@code ssend} does not return until the message has been received. The same holds for a send to another process whose data
     * need the rendezvous protocol: the receiver posts the receive of the data only when it waits for that receive, so a process that waits for its send
     * (see {@link MPISendRequest}), or sends the data of objects with {@code send} or {@code ssend}, lets the receives of objects that it has posted go
     * on, and so does a test.
     */
    static void progressObjectReceives()
    {
        for(MPIRecvRequest request : objectReceives)
            request.postDataIfSizeArrived();
    }

    /** Whether this process has receives of objects whose data are not posted yet (see {@link #progressObjectReceives}) */
    static boolean hasObjectReceives()
    {
        return !objectReceives.isEmpty();
    }

    /** MPI checks the primitive types itself, but a message of objects is as long as its bytes, so the objects are counted when they are read. */
    static XxDevTruncateException truncated(int source, int tag, int room)
    {
        return new XxDevTruncateException("Rank "+myRank+": message truncated: the message from rank <"+source+"> with tag <"+tag+"> has more than <"+room+"> objects, "
                + "but the receive has room for <"+room+"> elements");
    }

    @Override
    public Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status) throws XxDevException
    {
        MPIRecvRequest recvRequest = new MPIRecvRequest();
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
            MPIRecvRequest auxRequest = new MPIRecvRequest();
            ByteBuffer bb = ByteBuffer.allocateDirect(4);
            bb.order(ByteOrder.nativeOrder());
            recvRequest.setSize(bb.asIntBuffer());
            nativeIrecvDirect(bb,rankSrc,tag,context+auxContext,4,auxRequest);
            recvRequest.setAuxRequest(auxRequest);
            recvRequest.setObj(buf);
            recvRequest.setCount(count);
            recvRequest.setOffset(offset);
            recvRequest.setContext(context);
            objectReceives.add(recvRequest);
        }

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

    /** The transport (MPI) reads the memory of a non-blocking send after the call returns, whatever its size, so the data is always copied (native/mpidev) */
    @Override
    public boolean copiesNonBlockingSend(int bytes)
    {
        return true;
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
    private native void nativeIsendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendLong(long buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendShort(short buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIsendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);

    //Issend
    private native void nativeIssendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendLong(long buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendShort(short buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);
    private native void nativeIssendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, MPISendRequest req);

    //Irecv
    private native void nativeIrecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvInteger(int buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvDouble(double buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvFloat(float buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvLong(long buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvShort(short buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvBoolean(boolean buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvCharacter(char buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeIrecvDirect(Object buf, int rankSrc, int tag, int context, int length, MPIRecvRequest req);

    //Recv
    private native void nativeRecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvInteger(int buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvDouble(double buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvFloat(float buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvLong(long buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvShort(short buf[], int rankSrc, int tag, int context, int offset, int len, Status status);
    private native void nativeRecvBoolean(boolean buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeRecvCharacter(char buf[], int rankSrc, int tag, int context, int offset, int count, Status status);

    private native void nativeProbe(int rankSrc, int tag, int context, Status status);
    private native int nativeIprobe(int rankSrc, int tag, int context, Status status);
    private native void nativeInit();
    private native int nativeTagUpperBound();
    private native void nativeCreateContext(int context, int[] members);
    private native void nativeFreeContext(int context);
    private native void nativeFinish();

    private static native void nativeDeviceInit();
}
