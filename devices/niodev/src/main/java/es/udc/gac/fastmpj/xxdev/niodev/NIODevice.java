package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.LockSupport;

import es.udc.gac.fastmpj.xxdev.ConfigFile;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;

public class NIODevice extends Device
{
    private static final System.Logger LOG = System.getLogger(NIODevice.class.getName());
    private static final boolean TRACE = LOG.isLoggable(Level.TRACE);
    private static final long MIN_CONNECT_PAUSE_NANOS = 1_000_000L;
    private static final long MAX_CONNECT_PAUSE_NANOS = 50_000_000L;
    private static final int MAX_RANKS_IN_MESSAGE = 10;

    static ProcessID[] pids;
    private static int port;
    static String[] processNames;
    static ServerSocketChannel writableServerChannel;
    static ServerSocketChannel readableServerChannel;

    static final Map<String,String> properties = ConfigFile.load(NIODevice.class, "niodev.properties");
    static int myRank;
    static int nprocs;
    static int myPort;
    /** The protocol switch limit when the user does not choose one */
    private static final int DEFAULT_PSL = 64*1024;
    static int psl;

    /* Java NIO stuff */
    static Selector selector;
    static NIOSelectorThread selectorThread;
    static NIORendezvousSenders rendezvousSenders;
    static SocketChannel[] writableChannels;
    static SocketChannel[] readableChannels;

    /* Used to hold lock on sockets channels */
    static Semaphore[] writeLocks;
    static Semaphore[] readLocks;

    /* Used for storing posted receive requests */
    static List<NIORecvRequest> postedReceiveQueue = new LinkedList<>();

    /* Used for storing arrived receive requests */
    static List<NIORecvRequest> arrivedReceiveQueue = new LinkedList<>();

    /* Used for storing posted send requests for rendezvous protocol */
    static List<NIOSendRequest> postedSendRendezvousQueue = new LinkedList<>();

    /* Used for storing posted receive requests for rendezvous protocol */
    static Map<Integer, NIORecvRequest> receiveMap = new HashMap<>();

    /* This semaphore is used to hold lock on previous lists */
    static Semaphore semaphore = new Semaphore(1);

    public static Device createDevice()
    {
        NIODevice device = new NIODevice();
        device.setDeviceName("niodev");
        return device;
    }

    /** Number of ranks of the job that run on the node of this rank (those that have the same machine name). */
    static int ranksOnMyNode()
    {
        int count = 0;

        for(String name : processNames)
            if(name.equals(processNames[myRank]))
                count++;

        return count;
    }

    @Override
    public ProcessID[] init(String args[]) throws XxDevException
    {
        myRank = DeviceUtil.getRank();
        nprocs = DeviceUtil.getNprocs();
        psl = DeviceUtil.getPsl(DEFAULT_PSL);
        processNames = DeviceUtil.readMachineFile();
        port = DeviceUtil.getPort();
        pids = DeviceUtil.getPIDs();

        /* Reading configuration file */
        NIOProgress.reset();
        NIODeviceUtil.readConfigurationFile();

        int[] pList = new int[nprocs];
        writableChannels = new SocketChannel[nprocs];
        readableChannels = new SocketChannel[nprocs];
        writeLocks = new Semaphore[nprocs];
        readLocks = new Semaphore[nprocs];

        final InetAddress iaddress = localAddress();
        final NetworkInterface nic = interfaceOf(iaddress);

        for(int i=0;i<nprocs;i++)
        {
            pList[i] = port+(2*i);
            writableChannels[i] = null;
            readableChannels[i] = null;

            if(i != NIODevice.myRank)
            {
                writeLocks[i] = new Semaphore(1);
                readLocks[i] = new Semaphore(1);
            }
        }

        myPort = pList[myRank];

        LOG.log(Level.DEBUG, () -> "Initializing niodev: rank=" + myRank + ", nprocs=" + nprocs + ", psl=" + psl + ", interface="
                + (nic == null ? "none" : nic.getDisplayName()) + ", address=" + iaddress.getHostName() + "/" + iaddress.getHostAddress() + ", port=" + myPort);

        rendezvousSenders = new NIORendezvousSenders();

        connectPeers(iaddress, pList);

        for(int i=0;i<NIODevice.nprocs;i++)
        {
            if(i == NIODevice.myRank)
                continue;

            final int peer = i;
            LOG.log(Level.DEBUG, () -> "Connected to a peer: rank=" + myRank + ", peer=" + peer + ", writableChannel=" + writableChannels[peer]
                    + ", readableChannel=" + readableChannels[peer]);
        }

        xxdevBarrier();

        LOG.log(Level.DEBUG, () -> "Initialized niodev: rank=" + myRank + ", peers=" + (nprocs - 1));

        return pids;
    }

    /* Opens the channels with all the other processes and starts the thread that reads them */
    void connectPeers(InetAddress iaddress, int[] pList) throws XxDevException
    {
        /* Open the selector */
        try
        {
            selector = Selector.open();
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }

        if(nprocs>1)
            listenForPeers(iaddress, pList);

        selectorThread = new NIOSelectorThread();
        /*
           BUG: September, 2013

           The JVM exits when the only threads running are all daemon threads. Thus, if the main threads
            dies because of an exeception, the JVM now will exit
        */
        selectorThread.setDaemon(true);
        selectorThread.start();

        /* The selector thread already accepts the greater ranks: they do not have to wait until this process has connected to all the lower ones */
        final long deadline = System.nanoTime() + NIODeviceUtil.CONNECT_TIMEOUT_SECONDS * 1_000_000_000L;
        connectToLowerRanks(pList, deadline);

        /* All peers are connected? */
        awaitPeers(writableChannels, deadline);
        awaitPeers(readableChannels, deadline);
    }

    private InetAddress localAddress() throws XxDevException
    {
        try
        {
            return InetAddress.getByName(processNames[myRank]);
        }
        catch (UnknownHostException unkhe)
        {
            throw new XxDevException(unkhe);
        }
    }

    private static NetworkInterface interfaceOf(InetAddress iaddress) throws XxDevException
    {
        try
        {
            return NetworkInterface.getByInetAddress(iaddress);
        }
        catch(SocketException se)
        {
            throw new XxDevException(se);
        }
    }

    /*
     * Open two ServerSockets in ports: myPort and myPort+1, which the peers of a greater rank connect to. All of them may do it at the same time, so the
     * queue has room for all: the system does not answer a connection that does not fit, and the peer only tries again after one second, then two, four...
     */
    void listenForPeers(InetAddress iaddress, int[] pList) throws XxDevException
    {
        try
        {
            writableServerChannel = ServerSocketChannel.open();
            writableServerChannel.configureBlocking(false);
            writableServerChannel.socket().setReuseAddress(true);
            writableServerChannel.socket().bind(new InetSocketAddress(iaddress,pList[myRank]), nprocs);
            writableServerChannel.register(selector, SelectionKey.OP_ACCEPT);

            readableServerChannel = ServerSocketChannel.open();
            readableServerChannel.configureBlocking(false);
            readableServerChannel.socket().setReuseAddress(true);
            readableServerChannel.socket().bind(new InetSocketAddress(iaddress,(pList[myRank]+1)), nprocs);
            readableServerChannel.register(selector, SelectionKey.OP_ACCEPT);

            LOG.log(Level.DEBUG, () -> "Listening for peers: rank=" + myRank + ", writableAddress=" + writableServerChannel.socket().getLocalSocketAddress()
                    + ", readableAddress=" + readableServerChannel.socket().getLocalSocketAddress());
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
    }

    /* Every pair of processes opens its two channels from the process with the greater rank, which connects to the ports that the other one listens on */
    private void connectToLowerRanks(int[] pList, long deadline) throws XxDevException
    {
        for(int temp = 0; temp < nprocs - 1; temp++)
        {
            int peer = pids[temp].getRank();

            if(peer >= myRank)
                continue;

            SocketChannel readable = connectToPeer(true, temp, pList, deadline);

            synchronized (readableChannels)
            {
                readableChannels[peer] = readable;
            }

            SocketChannel writable = connectToPeer(false, temp, pList, deadline);

            synchronized (writableChannels)
            {
                writableChannels[peer] = writable;
            }
        }
    }

    /*
     * The peer may not be listening yet, so a failed attempt is repeated until it works (the peers start at different times). The pause between attempts is
     * an eighth of the time that has passed since the first one, from 1 to 50 ms: a short wait is not made much longer, and a long one does not keep a core busy.
     * A peer that is never there (its node is off the network, or it ended) is given up at the deadline.
     */
    private SocketChannel connectToPeer(boolean readable, int peerIndex, int[] pList, long deadline) throws XxDevException
    {
        final InetSocketAddress address = new InetSocketAddress(processNames[peerIndex], pList[peerIndex] + (readable ? 0 : 1));

        if(address.isUnresolved())
            throw new XxDevException("Rank " + myRank + " cannot connect to rank " + pids[peerIndex].getRank() + ": unknown host " + processNames[peerIndex]);

        final long start = System.nanoTime();

        while(true)
        {
            try
            {
                return openChannel(readable, peerIndex, address, deadline);
            }
            catch (IOException ioe)
            {
                if(System.nanoTime() - deadline >= 0)
                    throw new XxDevException("Rank " + myRank + " could not connect to rank " + pids[peerIndex].getRank() + " (" + processNames[peerIndex] + ":"
                            + address.getPort() + ")" + timeoutText() + ": " + ioe.getMessage(), ioe);

                LockSupport.parkNanos(Math.min(Math.max((System.nanoTime() - start) / 8, MIN_CONNECT_PAUSE_NANOS), MAX_CONNECT_PAUSE_NANOS));
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }
        }
    }

    /*
     * The first message of a channel is the rank of this process. The peer reads from the channel that this process
     * writes to, so the readable channels go to the port of the peer and the writable ones to the next one.
     *
     * The channel is not bound to a local address: the system would give it a local port that no other connection can use, and a large job would take all
     * those of a node. The interface is the one of the route to the peer, whose name chooses the network, and binding the channel would not change that.
     */
    private SocketChannel openChannel(boolean readable, int peerIndex, InetSocketAddress address, long deadline) throws IOException
    {
        final int peerRank = pids[peerIndex].getRank();
        LOG.log(Level.DEBUG, () -> "Connecting to a peer: rank=" + myRank + ", peer=" + peerRank + ", host=" + address.getHostString()
                + ", port=" + address.getPort() + ", channel=" + (readable ? "readable" : "writable"));

        SocketChannel channel = SocketChannel.open();

        try
        {
            channel.configureBlocking(true);
            channel.socket().connect(address, (int) Math.min(Math.max((deadline - System.nanoTime()) / 1_000_000, 1), Integer.MAX_VALUE));
            channel.write(ByteBuffer.allocate(Integer.SIZE/8).putInt(0, myRank));

            if(readable)
            {
                channel.configureBlocking(false);
                channel.register(selector,SelectionKey.OP_READ);
                /* The selector thread may be blocked in a select() that began without this channel */
                selector.wakeup();
            }

            channel.socket().setTcpNoDelay(true);
            NIODeviceUtil.configureSocketBuffers(channel.socket());

            return channel;
        }
        catch(IOException e)
        {
            channel.close();
            throw e;
        }
    }

    /* The selector thread accepts the channels of the greater ranks and wakes up the threads that wait here when all of them are connected */
    private static void awaitPeers(SocketChannel[] channels, long deadline) throws XxDevException
    {
        synchronized (channels)
        {
            while (NIOSelectorThread.getConnectedSocketChannels(channels) != nprocs)
            {
                long millis = (deadline - System.nanoTime()) / 1_000_000;

                if(millis <= 0)
                    throw new XxDevException("Rank " + myRank + ": " + missing(channels) + " did not connect" + timeoutText());

                try
                {
                    channels.wait(millis);
                }
                catch (InterruptedException e)
                {
                    throw new XxDevException(e);
                }
            }
        }
    }

    private static String timeoutText()
    {
        return " in " + NIODeviceUtil.CONNECT_TIMEOUT_SECONDS + " seconds (" + NIODeviceUtil.CONNECT_TIMEOUT_PARAMETER + " in niodev.properties)";
    }

    /* The ranks that have no channel, the first ones if they are many */
    private static String missing(SocketChannel[] channels)
    {
        List<String> ranks = new LinkedList<>();

        for(int i = 0; i < nprocs; i++)
            if(i != myRank && channels[i] == null)
                ranks.add(String.valueOf(i));

        int more = ranks.size() - MAX_RANKS_IN_MESSAGE;
        return (ranks.size() == 1 ? "rank " : "ranks ") + String.join(", ", more > 0 ? ranks.subList(0, MAX_RANKS_IN_MESSAGE) : ranks) + (more > 0 ? " and " + more + " more" : "");
    }

    @Override
    public ProcessID id()
    {
        return pids[myRank];
    }

    @Override
    public void finish() throws XxDevException
    {
        LOG.log(Level.DEBUG, () -> "Finishing niodev: rank=" + myRank);

        /* Stopping SelectorThread */
        NIODeviceUtil.stopSelectorThread();

        /* The sends of rendezvous data that are under way end; the idle threads of the pool go away */
        if(rendezvousSenders != null)
            rendezvousSenders.shutdown();

        /* Closing the selector */
        if(NIODevice.selector.isOpen())
        {
            try
            {
                NIODevice.selector.close();
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }
        }

        /* Closing all writable and readable channels */
        for (int i = 0; i < writableChannels.length; i++)
        {
            if(i == myRank)
                continue;

            try
            {
                if (writableChannels[i].isOpen())
                    writableChannels[i].close();

                if (readableChannels[i].isOpen())
                    readableChannels[i].close();
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }
        }

        if(nprocs>1)
        {
            /* Closing server channels */
            try
            {
                writableServerChannel.close();
                readableServerChannel.close();
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }
        }

        LOG.log(Level.DEBUG, () -> "Finished niodev: rank=" + myRank);
    }

    @Override
    public Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();

        int datatype = DeviceUtil.getDatatype(buf, offset, count);
        int dataSize = count * DeviceUtil.getDatatypeSize(datatype);
        NIOSendRequest sendRequest = new NIOSendRequest(myRank, rankDst, tag, context, buf, offset, count, datatype, dataSize);

        /*
         * 1) if datatype == DeviceUtil.OBJECT_TYPE => Serialize the buffer
          * 2) Local communication: sender and receiver are same process
         * 3) Network communication
         * 		3.1) if dataSize <= Protocol Switch Limit => EAGER message
         * 		3.2) if dataSize > Protocol Switch Limit => RENDEZVOUS message
         * 			3.2.1) Send RNDZV_START message
         */
        if(datatype == DeviceUtil.OBJECT_TYPE)
        {
            /* 1) if datatype == DeviceUtil.OBJECT_TYPE => Serialize the buffer */
            byte[] serializedBuffer = DeviceUtil.Serialize(buf, offset, count);
            dataSize = serializedBuffer.length;
            sendRequest.setDataSize(dataSize);
            sendRequest.setSerializedBuffer(serializedBuffer);
        }

        if(myRank == rankDst)
        {
            /* 2) Local communication */
            NIODeviceUtil.localSend(sendRequest);
            return sendRequest;
        }

        /* 3) Network communication */
        if (dataSize <= psl)
        {
            /* 3.1) if dataSize <= Protocol Switch Limit => EAGER message */
            if(TRACE)
                LOG.log(Level.TRACE, "Send posted: rank=" + myRank + ", dst=" + rankDst + ", tag=" + tag + ", context=" + context + ", bytes=" + dataSize + ", protocol=eager");

            NIODeviceUtil.sendEagerMessage(sendRequest);
            NIODeviceUtil.completeNIOSendRequest(sendRequest);
        }
        else
        {
            /* 3.2) if dataSize > Protocol Switch Limit => RENDEZVOUS message */
            if(TRACE)
                LOG.log(Level.TRACE, "Send posted: rank=" + myRank + ", dst=" + rankDst + ", tag=" + tag + ", context=" + context + ", bytes=" + dataSize + ", protocol=rendezvous");

            try
            {
                semaphore.acquire();
            }
            catch (InterruptedException e)
            {
                throw new XxDevException(e);
            }

            try
            {
                postedSendRendezvousQueue.add(sendRequest);

                /* 3.2.1) Send RNDZV_START messagee */
                NIODeviceUtil.sendRendezvousStart(sendRequest);
            }
            finally
            {
                semaphore.release();
            }
        }

        return sendRequest;
    }

    @Override
    public Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status) throws XxDevException
    {
        int rankSrc = srcPID.getRank();
        NIORecvRequest recvRequest = null;

        int datatype = DeviceUtil.getDatatype(buf, offset, count);

        /* Looking if this request has been posted or not */
        int position = -1;
        try
        {
            semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        try
        {
            position = arrivedReceiveQueue.indexOf(new NIORecvRequest(rankSrc, tag, context));
            /*
             * 1) There is a matching receive request in the arrivedReceiveQueue (see matchArrivedReceive)
             * 2) There is no matching receive request in the arrivedReceiveQueue:
             * 	  	2.1) So, we post it here in the postedReceiveQueue and when the SelectorThread
             * 	  		 will be posting some thing, it'll check it first in the postedReceiveQueue.
             */
            if (position != -1)
            {
                recvRequest = matchArrivedReceive(position, buf, offset, count, datatype, rankSrc, tag, context);
            }
            else
            {
                /* 2) There is no matching receive request in the arrivedReceiveQueue, posting one to postedReceiveQueue */
                if(TRACE)
                    LOG.log(Level.TRACE, "Receive posted: rank=" + myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context);

                recvRequest = new NIORecvRequest(rankSrc, myRank, tag, context, buf, offset, count, datatype, 0);

                /* 2.1) So, we post it here in the postedReceiveQueue */
                postedReceiveQueue.add(recvRequest);
            }
        }
        finally
        {
            semaphore.release();
        }

        return recvRequest;
    }

    /*
     * A receive that finds its message already in the arrivedReceiveQueue (the caller holds the semaphore):
     * 		1.1) Local communication: sender and receiver are same process
     * 		1.2) Network communication:
     * 			1.2.1) EAGER message => The message has already been received in a ByteBuffer
     * 			 	   so we just need to copy it to the user buffer
     * 			1.2.2) RENDEZVOUS message => Writing the RNDZV_ACK message, because we have
     * 				   received the RNDZV_START message from the sender and a matching
     * 			 	   receive is also posted
     */
    private NIORecvRequest matchArrivedReceive(int position, Object buf, int offset, int count, int datatype, int requestedSrc, int tag, int context) throws XxDevException
    {
        NIORecvRequest recvRequest = arrivedReceiveQueue.get(position);
        recvRequest.setBuffer(buf);
        recvRequest.setOffset(offset);
        recvRequest.setCount(count);
        recvRequest.setDatatype(datatype);

        if(myRank == recvRequest.getRankSrc())
        {
            /* 1.1) Local communication */
            NIODeviceUtil.localRecv(recvRequest);
            arrivedReceiveQueue.remove(position);
        }
        /* 1.2) Network communication */
        else if(recvRequest.getMessageType() == NIODeviceUtil.EAGER_MESSAGE)
        {
            /* 1.2.1) EAGER message */
            if(TRACE)
                LOG.log(Level.TRACE, "Receive matched an arrived message: rank=" + myRank + ", src=" + requestedSrc + ", tag=" + tag + ", context=" + context + ", protocol=eager");

            arrivedReceiveQueue.remove(position);
            NIODeviceUtil.completeNIORecvRequest(recvRequest);
            NIOByteBufferPool.putByteBufferInPool(recvRequest.getByteBuffer());
        }
        else if(recvRequest.getMessageType() == NIODeviceUtil.RENDEZVOUS_MESSAGE)
        {
            /* 1.2.2) RENDEZVOUS message */
            if(TRACE)
                LOG.log(Level.TRACE, "Receive matched an arrived message: rank=" + myRank + ", src=" + requestedSrc + ", tag=" + tag + ", context=" + context + ", protocol=rendezvous");

            /* Removing the receive request from the arrivedReceiveQueue and storing it in the receive Map */
            arrivedReceiveQueue.remove(position);
            int index = NIODeviceUtil.getNextRecvCounter();
            recvRequest.setIndexReceiveMap(index);
            receiveMap.put(index, recvRequest);

            /* Writing the RNDZV_ACK message, because we have received the RNDZV_START message from the sender */
            NIODeviceUtil.sendRendezvousACK(recvRequest);
        }
        else
            throw new XxDevException("Rank "+myRank+"->irecv: Message Type <> invalid in irecv!");

        return recvRequest;
    }

    @Override
    public Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
        int rankDst = destPID.getRank();

        int datatype = DeviceUtil.getDatatype(buf, offset, count);
        int dataSize = count * DeviceUtil.getDatatypeSize(datatype);
        NIOSendRequest sendRequest = new NIOSendRequest(myRank, rankDst, tag, context, buf, offset, count, datatype, dataSize);

        /*
         * 1) if datatype == DeviceUtil.OBJECT_TYPE => Serialize the buffer
          * 2) Local communication: sender and receiver are same process
         * 3) Network communication
         * 		3.1) Send RNDZV_START message
         */
        if(datatype == DeviceUtil.OBJECT_TYPE)
        {
            /* 1) if datatype == DeviceUtil.OBJECT_TYPE => Serialize the buffer */
            byte[] serializedBuffer = DeviceUtil.Serialize(buf, offset, count);
            dataSize = serializedBuffer.length;
            sendRequest.setDataSize(dataSize);
            sendRequest.setSerializedBuffer(serializedBuffer);
        }

        if(myRank == rankDst)
        {
            /* 2) Local communication */
            NIODeviceUtil.localSend(sendRequest);
            return sendRequest;
        }

        /* 3) Network communication */
        if(TRACE)
            LOG.log(Level.TRACE, "Send posted: rank=" + myRank + ", dst=" + rankDst + ", tag=" + tag + ", context=" + context + ", bytes=" + dataSize + ", protocol=rendezvous, synchronous=true");

        try
        {
            semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        try
        {
            postedSendRendezvousQueue.add(sendRequest);

            /* 3.1) Send RNDZV_START message */
            NIODeviceUtil.sendRendezvousStart(sendRequest);
        }
        finally
        {
            semaphore.release();
        }

        return sendRequest;
    }

    @Override
    public Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context) throws XxDevException
    {
        Request request = irecv(buf, offset, count, srcPID, tag, context, null);
        return request.iwait();
    }

    @Override
    public void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
         Request request = isend(buf, offset, count, destPID, tag, context);
         request.iwait();
    }

    @Override
    public void ssend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
    {
         Request request = issend(buf, offset, count, destPID, tag, context);
         request.iwait();
    }

    @Override
    public Status iprobe(ProcessID srcPID, int tag, int context) throws XxDevException
    {
        NIOProgress.poll();

        Status status = null;
        int rankSrc = srcPID.getRank();
        int position = -1;

        try
        {
            semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        try
        {
            position = arrivedReceiveQueue.indexOf(new NIORecvRequest(rankSrc, tag, context));

            if(position != -1)
            {
                NIORecvRequest recvRequest = arrivedReceiveQueue.get(position);
                status = new Status(recvRequest.getRankSrc(), recvRequest.getTag(), recvRequest.getDataSize(), recvRequest.getNumObjects());
            }
        }
        finally
        {
            semaphore.release();
        }

        return status;
    }

    @Override
    public Status probe(ProcessID srcPID, int tag, int context) throws XxDevException
    {
        Status status = null;
        boolean comp = false;

        SpinWait wait = new SpinWait();

        while (!comp)
        {
          status = this.iprobe(srcPID, tag, context);
          if (status != null)
            comp = true;
          else
            wait.pause();
        }
        return status;
    }

    @Override
    public int getThreadLevelSupport() throws XxDevException
    {
        return Device.THREAD_MULTIPLE;
    }

    private void xxdevBarrier() throws XxDevException
    {
        byte[] buf = new byte[1];

        if(myRank == 0)
        {
            for(int i=1;i<nprocs;i++)
                this.recv(buf, 0, 1, Device.ANY_PID, NIODeviceUtil.XXDEV_BARRIER_TAG, NIODeviceUtil.XXDEV_BARRIER_CONTEXT);

            for(int i=1;i<nprocs;i++)
                this.send(buf, 0, 1, pids[i], NIODeviceUtil.XXDEV_BARRIER_TAG, NIODeviceUtil.XXDEV_BARRIER_CONTEXT);
        }
        else
        {
            this.send(buf, 0, 1, pids[0], NIODeviceUtil.XXDEV_BARRIER_TAG, NIODeviceUtil.XXDEV_BARRIER_CONTEXT);
            this.recv(buf, 0, 1, pids[0], NIODeviceUtil.XXDEV_BARRIER_TAG, NIODeviceUtil.XXDEV_BARRIER_CONTEXT);
        }
    }
}
