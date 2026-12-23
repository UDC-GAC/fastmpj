package es.udc.gac.fastmpj.xxdev.smdev;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.lang.System.Logger.Level;
import java.net.URLClassLoader;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;


public class SMDeviceUtils {

    private static final System.Logger LOG = System.getLogger(SMDeviceUtils.class.getName());
    private static final boolean TRACE = LOG.isLoggable(Level.TRACE);

    public static final int SEND = 0;
    public static final int SSEND = 1;


    static int [] ranks = null;
    static ProcessID [] pids = null;
    static int nthreads = 0;
    static AtomicInteger registeredThreads = new AtomicInteger(0);
    static AtomicInteger initialized = new AtomicInteger(0);

    static int DEFAULT_THREADS_NUM = 2;
    static int psl;
    static int DEFAULT_CAPACITY = 512;

    static CyclicBarrier c;
    // Internal barrier
    static CyclicBarrier b;
    /**
     * Guarded by lock[i]
     * Handled with recvQueues
     */
    private static SMQueueManager[] sendQueues;
    /**
     * Guarded by lock[i]
     * Handled with recvQueues
     */
    private static SMQueueManager[] recvQueues;

    static Object[] lock;

    public static CyclicBarrier getBarrier(){
        return c;
    }


    /***
     * Wrapper a System.arraycopy
     */
    private static int NCOPIES = 0;
    private static void copy(Object src, int srcPos, Object dest, int destPos, int count, int nCopies){
        System.arraycopy(src, srcPos, dest, destPos, count);
        int i;
        if(nCopies>1){
            for(i=1; i<nCopies; i++){
                System.arraycopy(src, srcPos, dest, destPos, count);
            }
        }
    }

    public static void finish(){
        registeredThreads = new AtomicInteger(0);
        initialized = new AtomicInteger(0);
    }


    public static ProcessID [] init(int _nthreads, int rank, int _psl){
        // All the ranks are given the same values
        if(rank==0){

            // The first rank creates what is shared
            nthreads = _nthreads;
            ranks = new int[nthreads];
            pids = new ProcessID[nthreads];
            c = new CyclicBarrier(nthreads);
            b = new CyclicBarrier(nthreads);
            sendQueues = new SMQueueManager[nthreads];
            recvQueues = new SMQueueManager[nthreads];
            psl = _psl;

            lock = new Object[nthreads];

            initialized.incrementAndGet();
        }
        else{
            SpinWait wait = new SpinWait();

            while(initialized.compareAndSet(0, 0))// The others wait for rank 0
                wait.pause();
        }
        lock[rank] = new Object();
        ranks[rank] = rank;
        pids [rank] = new ProcessID(rank);
        sendQueues[rank] = new SMQueueManager(DEFAULT_CAPACITY);
        recvQueues[rank] = new SMQueueManager(DEFAULT_CAPACITY);
        registeredThreads.incrementAndGet();
        SpinWait wait = new SpinWait();

        while(registeredThreads.get()<nthreads)
            wait.pause();

        LOG.log(Level.DEBUG, () -> "smdev initialized: rank=" + rank + ", threads=" + _nthreads + ", psl=" + _psl);
        ProcessID [] tmp = new ProcessID[nthreads];
        for(int i = 0; i<nthreads; i++) tmp[i] = pids[i];
        return tmp;
    }

    /**
     * Whether a message of this many bytes is sent with the eager protocol: the device keeps a copy of it and the send is complete at once.
     * The protocol switch limit is the size above which the rendezvous protocol is used, so a message of exactly that size is eager.
     */
    public static boolean isEager(int bytes){
        return bytes <= psl;
    }

    public static ProcessID id(int rank){
        return pids[rank];
    }


    public static int setStatusCount(Object buf, int count){
        Class<?> ccl = buf.getClass().getComponentType();
        if(ccl.isPrimitive()){
            if      (ccl == Byte.TYPE)      return count*(Byte.SIZE/8);
            else if (ccl == Integer.TYPE)   return count*(Integer.SIZE/8);
            else if (ccl == Double.TYPE)	return count*(Double.SIZE/8);
            else if (ccl == Float.TYPE)		return count*(Float.SIZE/8);
            else if (ccl == Long.TYPE)		return count*(Long.SIZE/8);
            else if (ccl == Short.TYPE)		return count*(Short.SIZE/8);
            else if (ccl == Boolean.TYPE)	return count;
            else if (ccl == Character.TYPE) return count*(Character.SIZE/8);
            else return count;
        }
        else return count;
    }

    /* A message longer than the receive is an error of the process that receives (MPI_ERR_TRUNCATE) */
    private static XxDevTruncateException truncated(int src, int tag, int dest, String size, int room){
        return new XxDevTruncateException("Rank "+dest+": message truncated: the message from rank <"+src+"> with tag <"+tag+"> has "+size+
                ", but the receive has room for <"+room+"> elements");
    }

    public static SMRequest isend(Object buf, int offset, int count, ProcessID destPID,
            int tag, int context, int myrank, int protocol) throws XxDevException{

        SMRequest req = null;
        int dest = destPID.getRank();

        boolean isObject = false;
        Object newBuf = null;
        ByteArrayOutputStream baos = null;
        ObjectOutputStream oos = null;
        boolean found = false;
        boolean eager = false;

        int statusCount = -2;
        int numObjects = -1;

        // Serialize:
        isObject = isObject(buf);
        if(isObject){
            Class<?> cl = buf.getClass();
            numObjects = count;
            // Serialize
            try{
                baos = new ByteArrayOutputStream();
                oos = new ObjectOutputStream(baos);
                if (cl.isArray()){ // Array of objects
                    for(int i=0;i<count;i++)
                        oos.writeObject(java.lang.reflect.Array.get(buf,i+offset));
                }
                else{
                    if(offset != 0 || count != 1)
                        throw new XxDevException("Incorrect offset or count for sending a single object!!");
                    oos.writeObject(buf);
                }
                oos.flush();
                oos.close();
            } catch (IOException e) {
                throw new XxDevException(e);
            }
        }
        else numObjects = 0;

        synchronized(lock[dest]){
            req = recvQueues[dest].deleteAndGet(tag, context, myrank);
            found = (req != null);

            if(!found){
                if (!isObject){
                    Class<?> ccl = buf.getClass().getComponentType();
                    if      (ccl == Byte.TYPE)  {
                        statusCount = count*(Byte.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new byte[count];
                        }
                    }
                    else if (ccl == Integer.TYPE)   {
                        statusCount = count*(Integer.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new int[count];
                        }
                    }
                    else if (ccl == Double.TYPE){
                        statusCount = count*(Double.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new double[count];
                        }
                    }
                    else if (ccl == Float.TYPE){
                        statusCount = count*(Float.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new float[count];
                        }
                    }
                    else if (ccl == Long.TYPE){
                        statusCount = count*(Long.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new long[count];
                        }
                    }
                    else if (ccl == Short.TYPE){
                        statusCount = count*(Short.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new short[count];
                        }
                    }
                    else if (ccl == Boolean.TYPE){
                        statusCount = count;
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new boolean[count];
                        }
                    }
                    else if (ccl == Character.TYPE){
                        statusCount = count*(Character.SIZE/8);
                        if(isEager(statusCount)){
                            eager = true;
                            newBuf = new char[count];
                        }
                    }
                    if(eager){
                    copy(buf, offset, newBuf, 0, count,NCOPIES);
                    }
                    else      newBuf = buf;

                }
                else{
                    newBuf = baos.toByteArray();
                    statusCount = ((byte[])newBuf).length;
                    if(isEager(statusCount)) eager = true;
                }
                int reqOffset = 0;
                if(!eager) reqOffset = offset;
                req = new SMSendRequest(tag, context, myrank, dest, count, reqOffset, newBuf,statusCount);
                req.setNumObjects(numObjects);
                req.setSerialized(isObject);
                sendQueues[dest].insert(req);
            }
        }
        if(TRACE)
            LOG.log(Level.TRACE, "Message sent: rank=" + myrank + ", dst=" + dest + ", tag=" + tag + ", context=" + context + ", count=" + count
                    + ", synchronous=" + (protocol == SSEND) + ", " + (found ? "match=posted receive" : "match=none, protocol=" + (eager ? "eager" : "rendezvous")));
        if(found){// A request that is found is the one of a posted receive
            if(req.getTag()==-2) req.setTag(tag);
            if(req.getSrc()==-2) req.setSrc(myrank);
            if (!isObject){
                int realCount;
                if (req.getCount()<=count) realCount = req.getCount();
                else realCount = count;
                if(count>req.getCount()) req.setError(truncated(myrank, req.getTag(), dest, "<"+count+"> elements", req.getCount()));
                req.setCount(realCount);
                statusCount =  setStatusCount(buf,realCount);
                req.setStatusCount(statusCount);
                req.setNumObjects(numObjects);
                copy(buf, offset, req.getBuf(), req.getOffset(), realCount, NCOPIES);
            }
            else{
                byte[] tmp = baos.toByteArray();
                req.setStatusCount(tmp.length);
                if(req.getCount()<count){
                    req.setError(truncated(myrank, req.getTag(), dest, "<"+count+"> objects", req.getCount()));
                    int realCount = req.getCount();
                    req.setNumObjects(req.getCount());
                    int bigCount = count;
                    int bigStatusCount = tmp.length;
                    int diff = bigCount-realCount;
                    int bytesPerObject = bigStatusCount/bigCount;
                    req.setStatusCount(bigStatusCount-(bytesPerObject*diff));
                }
                else req.setNumObjects(count);
                ((SMRecvRequest)req).setSerializedBuf(tmp);
                req.setSerialized(true);
            }
        }
        /*
         * req is the request of the receive that was posted and belongs to the receiver, who gets its errors (a truncation): the
         * sender gets a request of its own, which is complete because the message has been copied into the receive. It is built before
         * the receive is completed: the receiver goes on from that moment, and a sender that is still busy then posts its next receive
         * late, so that the answer arrives before it and has to be copied twice.
         */
        SMRequest sent = null;

        if(found){
            sent = new SMSendRequest(req.getTag(), context, myrank, dest, count, offset, null, req.getStatusCount());
            sent.setNumObjects(req.getNumObjects());
            sent.setCompleted(true);
        }

        if((eager&& (protocol!=SSEND)) || found) req.setCompleted(true);

        return found ? sent : req;
    }

    public static SMRequest irecv(Object buf, int offset, int count, ProcessID srcPID,
            int tag, int context, int myrank) throws XxDevException{
        int src = srcPID.getRank();
        SMRequest req = null;
        boolean found = false;
        XxDevException truncation = null;

        synchronized(lock[myrank]){
            req = sendQueues[myrank].deleteAndGet(tag, context, src);
            found = (req != null);

            if(!found){
                req = new SMRecvRequest(tag,context,src, myrank, count,offset,buf,0);
                recvQueues[myrank].insert(req);
            }
        }
        if(TRACE)
            LOG.log(Level.TRACE, "Receive posted: rank=" + myrank + ", src=" + src + ", tag=" + tag + ", context=" + context + ", count=" + count
                    + ", match=" + (found ? "queued message" : "none"));

        if(found){
            if (!req.isSerialized()) {
                int realCount;
                if (req.getCount()<=count) realCount = req.getCount();
                else {
                    realCount = count;
                    truncation = truncated(req.getSrc(), req.getTag(), myrank, "<"+req.getCount()+"> elements", count);
                }
                copy(req.getBuf(), req.getOffset(), buf, offset, realCount,NCOPIES);
                if(realCount!=req.getCount()){req.setCount(realCount);
                req.setStatusCount(setStatusCount(buf,realCount));}
            }
            else {
                // Deserialize
                try{
                    synchronized(req){
                        ByteArrayInputStream bin = new ByteArrayInputStream((byte [])req.getBuf());
                        MyObjectInputStream ois = new MyObjectInputStream(bin);

                        ois.setClassLoader((URLClassLoader)Thread.currentThread().getContextClassLoader());
                        Object obj;
                        int realCount;
                        if(req.getCount()<=count) realCount = req.getCount();
                        else {
                            realCount = count;
                            truncation = truncated(req.getSrc(), req.getTag(), myrank, "<"+req.getCount()+"> objects", count);
                            int oldCount = req.getCount();
                            int oldStatusCount = req.getStatusCount();
                            int diff = oldCount-realCount;
                            int bytesPerObject = oldStatusCount/oldCount;
                            req.setCount(realCount);
                            req.setNumObjects(realCount);
                            req.setStatusCount(oldStatusCount-(bytesPerObject*diff));
                        }
                        for(int i=0;i<realCount;i++){
                            obj = ois.readObject();
                            ((Object[])buf)[i+offset] = obj;
                        }
                    }
                }

                catch (IOException e) {
                    throw new XxDevException(e);
                } catch (ClassNotFoundException e) {
                    throw new XxDevException(e);
                }
            }
            req.setSerialized(false);// Already deserialized
            req.setCompleted(true);

            /* The send request is complete (its sender does not wait for more): the error is only for this receive */
            if(truncation != null)
                throw truncation;
        }
        return req;
    }

    public static Status iprobe(ProcessID srcPID, int tag, int context, int myrank){
        SMSendRequest request=null;
        Status status = null;
        synchronized(lock[myrank]){
            request = (SMSendRequest)sendQueues[myrank].check(tag,context,srcPID.getRank());
        }
        if (request != null) {
            int stTag = -1;
            if(tag==-2) stTag = request.getTag(); else stTag = tag;

            status = new Status(request.getSrc(),stTag,request.getStatusCount());
            status.setNumObj(request.getNumObjects());
        }

        return status;
    }

    public static boolean isObject(Object buf){
        Class<?> cl = buf.getClass();
        Class<?> ccl = buf.getClass().getComponentType();
        boolean isObject = false;

        if (cl.isArray()) {

            if(!ccl.isPrimitive()) {
                isObject = true;
            }
        }
        else isObject = true;
        return isObject;
    }
}
