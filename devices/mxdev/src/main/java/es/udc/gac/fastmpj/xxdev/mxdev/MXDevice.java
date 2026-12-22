package es.udc.gac.fastmpj.xxdev.mxdev;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.IntFunction;

import es.udc.gac.fastmpj.xxdev.ConfigFile;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;

/**
 * The device for Myrinet MX (and Open-MX). A known limitation: the number of objects of a message that is probed is not known,
 * {@link #probe} and {@link #iprobe} give 0 as the number of objects. A message of objects is two messages, the size of the bytes and the
 * bytes, and the probe of MX gives the match bits (all 64 are used) and the length of the message, not its contents, so the number of
 * objects is only known when the message is received (an object should be sent as one message).
 */
public class MXDevice extends Device
{
    private static final System.Logger LOG = System.getLogger(MXDevice.class.getName());
    private static final String BOARD_ID = "boardID";
    private static final int DEFAULT_BOARD_ID = 0;

    private static ProcessID[] pids;
    private static int myRank;
    /** The receives of objects that have not completed, in the order in which they were posted (see {@link #progressObjectReceives}) */
    private static final Queue<MXRecvRequest> objectReceives = new ConcurrentLinkedQueue<>();
    private static int boardid = DEFAULT_BOARD_ID;
    private static int MAX_ENDPOINTS = 0;
    private static List<String> nodeNames = null;
    private static List<Integer> processesPerNode = null;
    private static final Map<String,String> properties = ConfigFile.load(MXDevice.class, "mxdev.properties");

    static
    {
        String value = properties.get(BOARD_ID);

        if(value!=null)
        {
            try
            {
                boardid = Integer.parseInt(value);
            }
            catch(Exception e)
            {
                boardid = DEFAULT_BOARD_ID;
            }
        }

        System.loadLibrary("mxdev");
        MAX_ENDPOINTS = nativeDeviceInit(boardid);
    }

    static ProcessID[] getPids()
    {
        return pids;
    }

    public static Device createDevice()
    {
        MXDevice device = new MXDevice();
        device.setDeviceName("mxdev");
        return device;
    }

    private static List<String> getNodeNames(String[] processesNames)
    {
        MXDevice.nodeNames = new ArrayList<>();
        MXDevice.processesPerNode = new ArrayList<>();
        int i = 0;

        for(i=0;i<processesNames.length;i++)
        {
            int index = MXDevice.nodeNames.indexOf(processesNames[i]);

            if(index == -1)
            {
                MXDevice.nodeNames.add(processesNames[i]);
                MXDevice.processesPerNode.add(1);
            }
            else
                MXDevice.processesPerNode.set(index, MXDevice.processesPerNode.get(index)+1);
        }

        return MXDevice.nodeNames;
    }

    private static List<Integer> getProcessesPerNode(String[] processesNames)
    {
        if(MXDevice.processesPerNode == null)
            MXDevice.getNodeNames(processesNames);

        return MXDevice.processesPerNode;
    }

    /* "host:value" of every process, separated by commas */
    private static String describe(String[] processesNames, IntFunction<Object> value)
    {
        StringBuilder text = new StringBuilder();

        for(int i = 0; i < processesNames.length; i++)
        {
            if(i > 0)
                text.append(", ");

            text.append(processesNames[i]).append(':').append(value.apply(i));
        }

        return text.toString();
    }

    private static String describeNodes(List<String> nodeNames, List<Integer> processesPerNode)
    {
        StringBuilder text = new StringBuilder();

        for(int i = 0; i < nodeNames.size(); i++)
        {
            if(i > 0)
                text.append(", ");

            text.append(nodeNames.get(i)).append(':').append(processesPerNode.get(i));
        }

        return text.toString();
    }

    @Override
    public ProcessID[] init(String[] args) throws XxDevException
    {
        myRank = DeviceUtil.getRank();
        pids = DeviceUtil.getPIDs();
        int nprocs = DeviceUtil.getNprocs();
        String[] processesNames = DeviceUtil.readMachineFile();
        List<String> nodeNames = MXDevice.getNodeNames(processesNames);
        List<Integer> processesPerNode = MXDevice.getProcessesPerNode(processesNames);
        int[] cont = new int[nodeNames.size()];
        int[] endpointsIDs = new int[nprocs];
        int i = 0, j = 0;

        for(i=0;i<nodeNames.size();i++)
        {
            Integer num = processesPerNode.get(i);
            cont[i] = 0;

            if(myRank < num+j)
            {
                if(num > MAX_ENDPOINTS)
                    throw new XxDevException("Requested "+num+" processes in "+nodeNames.get(i)+" machine" +
                            " but the number of availables endpoints is "+MAX_ENDPOINTS+". Please check your MX/Open-MX configuration.");
            }
            j+=num;
        }

        for(i=0;i<processesNames.length;i++)
        {
            int index = nodeNames.indexOf(processesNames[i]);

            if(index == -1)
                throw new XxDevException(processesNames[i]+" machine not found in process list!! (This should never happen)");

            endpointsIDs[i]=cont[index];
            cont[index]++;
        }

        LOG.log(System.Logger.Level.DEBUG, () -> "Topology: rank=" + myRank + ", maxEndpoints=" + MAX_ENDPOINTS
                + ", processes=" + describe(processesNames, k -> pids[k].getRank())
                + ", endpoints=" + describe(processesNames, k -> endpointsIDs[k])
                + ", nodes=" + describeNodes(nodeNames, processesPerNode));

        for(i=0;i<processesNames.length;i++)
        {
            if(processesNames[i].compareTo("localhost") != 0)
                processesNames[i] = processesNames[i]+":"+boardid;
        }

        nativeInit(myRank,processesNames,endpointsIDs,boardid);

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
        MXSendRequest sendRequest = new MXSendRequest(myRank,tag);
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
            MXSendRequest auxsendRequest = new MXSendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+1024, 0, 1, auxsendRequest);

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
            nativeSendInteger(size, rankDst, tag, context+1024, 0, 1);

            if(rankDst == myRank)
                progressObjectReceives();
            if(hasObjectReceives())
            {
                // The blocking send of the data would not let the receives of objects of this process go on while it waits for its receive
                MXSendRequest dataRequest = new MXSendRequest(myRank,tag);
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
        MXSendRequest sendRequest = new MXSendRequest(myRank,tag);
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
            MXSendRequest auxsendRequest = new MXSendRequest(myRank,tag);
            nativeIsendInteger(size, rankDst, tag, context+1024, 0, 1, auxsendRequest);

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
            nativeSendInteger(size, rankDst, tag, context+1024, 0, 1);

            if(rankDst == myRank)
                progressObjectReceives();
            if(hasObjectReceives())
            {
                // As in send: the wait for the receive lets the receives of objects of this process go on
                MXSendRequest dataRequest = new MXSendRequest(myRank,tag);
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

    static void forgetObjectReceive(MXRecvRequest request)
    {
        objectReceives.remove(request);
    }

    /**
     * A message of objects is two messages (the size and the data) and a receive posts the receive of the data when its process waits or tests, once the
     * size has arrived. A process that sends objects to itself, with the receive posted before, and waits for its send before it waits for the receive,
     * would wait for ever if a send to the same process completes only when a receive that matches it is posted. So the send posts the receive of the
     * data of the receives that are ready, in the order in which they were posted, which keeps the order of the messages. It is done between the size
     * and the data, because the send of the data of {@code send} and {@code ssend} does not return until the message has been received. The same holds
     * for a send to another process whose data need the rendezvous protocol: the receiver posts the receive of the data only when it waits for that
     * receive, so a process that waits for its send (see {@link MXSendRequest}), or sends the data of objects with {@code send} or {@code ssend}, lets
     * the receives of objects that it has posted go on, and so does a test.
     */
    static void progressObjectReceives()
    {
        for(MXRecvRequest request : objectReceives)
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
        MXRecvRequest recvRequest = new MXRecvRequest();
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
            MXRecvRequest auxRequest = new MXRecvRequest();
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

    /** The transport (MX) reads the memory of a non-blocking send after the call returns, whatever its size, so the data is always copied (native/mxdev) */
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
    private native void nativeIsendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendLong(long buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendShort(short buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIsendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);

    //Issend
    private native void nativeIssendByte(byte buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendInteger(int  buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendDouble(double buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendFloat(float buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendLong(long buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendShort(short buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendBoolean(boolean buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);
    private native void nativeIssendCharacter(char buf[], int rankDst, int tag, int context, int offset, int count, MXSendRequest req);

    //Irecv
    private native void nativeIrecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvInteger(int buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvDouble(double buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvFloat(float buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvLong(long buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvShort(short buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvBoolean(boolean buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvCharacter(char buf[], int rankSrc, int tag, int context, int offset, int count, MXRecvRequest req);
    private native void nativeIrecvDirect(Object buf, int rankSrc, int tag, int context, int length, MXRecvRequest req);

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
    private native void nativeInit(int rank, String[] processNames, int[] ranks, int boardid);
    private native void nativeFinish();

    private static native int nativeDeviceInit(int boardID);
}
