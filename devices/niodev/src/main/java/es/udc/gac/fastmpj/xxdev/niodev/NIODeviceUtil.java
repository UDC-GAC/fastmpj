package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.concurrent.Semaphore;

import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;

class NIODeviceUtil
{
    private static final System.Logger LOG = System.getLogger(NIODeviceUtil.class.getName());
    private static final boolean TRACE = LOG.isLoggable(Level.TRACE);

    /* CONSTANTS */
    /* Bytes asked for the buffers of the sockets; 0 leaves them to the operating system, which sizes them as the traffic needs (see niodev.properties) */
    static int SEND_BUFFER_SIZE = 0;
    static int RECV_BUFFER_SIZE = 0;
    static final int MIN_SOCKET_BUFFER_SIZE = 8192;
    /* Bytes of data that a rendezvous send copies and writes at a time; a multiple of 8, so that a chunk has whole elements of any type */
    static int RNDZV_CHUNK_SIZE = 65536;
    static final String SEND_BUFFER_SIZE_PARAMETER = "SO_SNDBUF";
    static final String RECV_BUFFER_SIZE_PARAMETER = "SO_RCVBUF";
    static final String SPIN_TIME_PARAMETER = "SPIN_TIME_US";
    static final String CONNECT_TIMEOUT_PARAMETER = "CONNECT_TIMEOUT";
    private static final int DEFAULT_CONNECT_TIMEOUT_SECONDS = 300;
    private static final int MAX_CONNECT_TIMEOUT_SECONDS = 86_400;

    /* How long MPI.Init waits for the connections with all the other processes */
    static int CONNECT_TIMEOUT_SECONDS = DEFAULT_CONNECT_TIMEOUT_SECONDS;
    static final String PROGRESS_DRIVER_PARAMETER = "PROGRESS_DRIVER";
    /* Nanoseconds that the thread that waits in NIORequest.iwait() polls before it blocks; 0 = never poll. It is read once, in readConfigurationFile() */
    static volatile long SPIN_NANOS = 0;

    /*
     * MESSAGE FORMAT	: | MESSAGE_TYPE | MESSAGE_HEADER | MESSAGE_DATA |
     * MESSAGE HEADER FORMAT: | SOURCE_RANK | TAG | CONTEXT | DATA_SIZE | INDEX_RECEIVE_MAP | NUM_OBJECTS |
     *
     * NUM_OBJECTS is only set in the messages that can be probed (the eager message and the start of the rendezvous
     * protocol) and only for objects, which travel as one serialized stream whose size in bytes says nothing about
     * how many objects it holds: the receiver can only learn it by deserializing, which a probe cannot do.
     */
    static final int MESSAGE_TYPE_SIZE = DeviceUtil.INTEGER_SIZE;
    static final int HEADER_NUM_FIELDS = 6;
    static final int HEADER_FIELD_SIZE = DeviceUtil.INTEGER_SIZE;
    static final int HEADER_SIZE = HEADER_FIELD_SIZE * NIODeviceUtil.HEADER_NUM_FIELDS;
    static final int MESSAGE_OVERHEAD = MESSAGE_TYPE_SIZE + HEADER_SIZE;

    /* MESSAGE TYPES */
    static final int UNDEFINED_MESSAGE = -1;
    static final int END_OF_STREAM = -2;
    static final int EAGER_MESSAGE = 100;
    static final int RENDEZVOUS_MESSAGE = 200;

    /* CONTROL MESSAGES TYPES FOR RENDEZVOUS PROTOCOL */
    static final int RNDZV_START = 201;
    static final int RNDZV_ACK = 202;
    static final int RNDZV_DATA = 203;

    /* Used for storing the message header. It belongs to whoever has the right to read the network: the selector thread or, with the progress driver, the thread that holds the lock of NIOProgress */
    private static int[] header = new int[HEADER_NUM_FIELDS];

    /* Used as index in receive Map for receive requests */
    private static int recvCounter = 0;

    /* Used for the private basic implementation of the barrier collective used in init and finish methods */
    static final int XXDEV_BARRIER_TAG = 65535;
    static final int XXDEV_BARRIER_CONTEXT = 65535;


    static void stopSelectorThread() throws XxDevException
    {
        /* A thread that drives the progress leaves, and the selector thread does not wait for it */
        NIOProgress.shutdown();

        if(NIODevice.selectorThread.isAlive())
            NIODevice.selectorThread.stopThread();

        /* Waking up the selector */
        if(NIODevice.selector.isOpen())
        {
            try
            {
                NIODevice.selector.wakeup();
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }

            try
            {
                NIODevice.selectorThread.join();
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                throw new XxDevException(e);
            }
        }
    }

    /* EAGER PROTOCOL */
    static void sendEagerMessage(NIOSendRequest sendRequest) throws XxDevException
    {
        int totalSize = NIODeviceUtil.MESSAGE_OVERHEAD + sendRequest.getDataSize();

        ByteBuffer byteBuffer = NIOByteBufferPool.getByteBuffer(NIOByteBufferPool.BYTE_BUFFER_EAGER_SEND_MESSAGE);

        /* Copying the data header to the byte buffer */
        NIODeviceUtil.copyHeader2ByteBuffer(NIODevice.myRank, sendRequest.getTag(), sendRequest.getContext(), sendRequest.getDataSize(), -1, numObjects(sendRequest), NIODeviceUtil.EAGER_MESSAGE, byteBuffer);

        /* Copying user buffer to the ByteBuffer */
        if(sendRequest.getDatatype() != DeviceUtil.OBJECT_TYPE)
            NIODeviceUtil.copyData2ByteBuffer(sendRequest.getBuffer(), sendRequest.getOffset(), sendRequest.getCount(), sendRequest.getDatatype(), byteBuffer);
        else
            NIODeviceUtil.copyData2ByteBuffer(sendRequest.getSerializedBuffer(), 0, sendRequest.getSerializedBuffer().length, DeviceUtil.BYTE_TYPE, byteBuffer);

        /* Send the buffer through the network */
        byteBuffer.position(0).limit(totalSize);
        int sendBytes = NIODeviceUtil.send(sendRequest.getRankDst(), NIODevice.writableChannels[sendRequest.getRankDst()], byteBuffer);

        if(sendBytes != totalSize)
            throw new XxDevException("Rank "+NIODevice.myRank+"->sendEagerMessage: Sent <"+sendBytes+"> of <"+totalSize+"> bytes");

        NIOByteBufferPool.putByteBuffer(NIOByteBufferPool.BYTE_BUFFER_EAGER_SEND_MESSAGE);

        if(TRACE)
            LOG.log(Level.TRACE, "Eager message sent: rank=" + NIODevice.myRank + ", dst=" + sendRequest.getRankDst() + ", tag=" + sendRequest.getTag()
                    + ", context=" + sendRequest.getContext() + ", bytes=" + sendRequest.getDataSize());
    }

    static void recvEagerMessage(SocketChannel socketChannel) throws XxDevException
    {
        /* The header was received with the message type: see readMessageStart() */
        /* Getting the fields of the message header */
        int rankSrc = header[0];
        int tag = header[1];
        int context = header[2];
        int dataSize = header[3];
        int numObjects = header[5];

        /* Looking if this request has been posted or not */
        NIORecvRequest recvRequest = null;
        int position = -1;
        try
        {
            NIODevice.semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        ByteBuffer recvBuffer = null;
        position = NIODevice.postedReceiveQueue.indexOf(new NIORecvRequest(rankSrc, tag, context));
        /*
         * 1) There is a matching receive request posted in the postedReceiveQueue: receiving in eagerReceiveByteBuffer
         * 2) There is no matching receive request posted in the postedReceiveQueue, adding one to arrivedReceiveQueue: receiving in ByteBufferPool
         */
        if(position != -1)
        {
            if(TRACE)
                LOG.log(Level.TRACE, "Eager message received: rank=" + NIODevice.myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context
                        + ", bytes=" + dataSize + ", match=posted receive");

            /* 1) There is a matching receive request posted in the postedReceiveQueue: receiving in eagerReceiveByteBuffer */
            recvRequest = NIODevice.postedReceiveQueue.get(position);
            recvRequest.setMessageType(NIODeviceUtil.EAGER_MESSAGE);
            recvBuffer = NIOByteBufferPool.getByteBuffer(NIOByteBufferPool.BYTE_BUFFER_EAGER_RECEIVE_MESSAGE);
        }
        else
        {
            if(TRACE)
                LOG.log(Level.TRACE, "Eager message received: rank=" + NIODevice.myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context
                        + ", bytes=" + dataSize + ", match=none, queued as an unexpected message");

            /* 2) There is no matching receive request posted in the postedReceiveQueue, adding one to arrivedReceiveQueue: receiving in ByteBufferPool */
            recvRequest = new NIORecvRequest(rankSrc, NIODevice.myRank, tag, context, dataSize, NIODeviceUtil.EAGER_MESSAGE);
            recvRequest.setNumObjects(numObjects);
            recvBuffer = NIOByteBufferPool.getByteBufferFromPool(dataSize);
            NIODevice.arrivedReceiveQueue.add(recvRequest);
        }

        recvRequest.setByteBuffer(recvBuffer);

        /* Receive the buffer from the network */
        recvBuffer.position(0).limit(dataSize);
        int recvBytes = NIODeviceUtil.recv(rankSrc, socketChannel, recvBuffer);

        if(recvBytes != dataSize)
            throw new XxDevException("Rank "+NIODevice.myRank+"->recvEagerMessage: Bad received data <"+recvBytes+"> of <"+dataSize+"> bytes");

        recvRequest.setRankSrc(rankSrc);
        recvRequest.setTag(tag);
        recvRequest.setDataSize(dataSize);

        if(position != -1)
        {
            /* If the receive request was posted by the user, we can complete this receive request here */
            NIODevice.postedReceiveQueue.remove(position);
            NIODeviceUtil.completeNIORecvRequest(recvRequest);
            NIOByteBufferPool.putByteBuffer(NIOByteBufferPool.BYTE_BUFFER_EAGER_RECEIVE_MESSAGE);
        }

        NIODevice.semaphore.release();
    }

    /* RENDEZVOUS PROTOCOL */
    static void sendRendezvousStart(NIOSendRequest sendRequest) throws XxDevException
    {
        ByteBuffer byteBuffer = NIOByteBufferPool.getByteBuffer(NIOByteBufferPool.BYTE_BUFFER_RENDEZVOUS_CONTROL_START_MESSAGE);

        /* Copying the data header to the byte buffer */
        NIODeviceUtil.copyHeader2ByteBuffer(NIODevice.myRank, sendRequest.getTag(), sendRequest.getContext(), sendRequest.getDataSize(), -1, numObjects(sendRequest), NIODeviceUtil.RNDZV_START, byteBuffer);

        /* Send the buffer through the network */
        byteBuffer.position(0).limit(NIODeviceUtil.MESSAGE_OVERHEAD);
        int sendBytes = NIODeviceUtil.send(sendRequest.getRankDst(), NIODevice.writableChannels[sendRequest.getRankDst()], byteBuffer);

        if(sendBytes != NIODeviceUtil.MESSAGE_OVERHEAD)
            throw new XxDevException("Rank "+NIODevice.myRank+"->sendRendezvousStart: Sent <"+sendBytes+"> of <"+NIODeviceUtil.MESSAGE_OVERHEAD+"> bytes");

        NIOByteBufferPool.putByteBuffer(NIOByteBufferPool.BYTE_BUFFER_RENDEZVOUS_CONTROL_START_MESSAGE);

        if(TRACE)
            LOG.log(Level.TRACE, "Rendezvous start sent: rank=" + NIODevice.myRank + ", dst=" + sendRequest.getRankDst() + ", tag=" + sendRequest.getTag()
                    + ", context=" + sendRequest.getContext() + ", bytes=" + sendRequest.getDataSize());
    }

    static void sendRendezvousACK(NIORecvRequest recvRequest) throws XxDevException
    {
        ByteBuffer byteBuffer = NIOByteBufferPool.getByteBuffer(NIOByteBufferPool.BYTE_BUFFER_RENDEZVOUS_CONTROL_ACK_MESSAGE);

        /* Copying the data header to the byte buffer */
        NIODeviceUtil.copyHeader2ByteBuffer(NIODevice.myRank, recvRequest.getTag(), recvRequest.getContext(), recvRequest.getDataSize(), recvRequest.getIndexReceiveMap(), 0, NIODeviceUtil.RNDZV_ACK, byteBuffer);

        /* Send the buffer through the network */
        byteBuffer.position(0).limit(NIODeviceUtil.MESSAGE_OVERHEAD);
        int sendBytes = NIODeviceUtil.send(recvRequest.getRankSrc(), NIODevice.writableChannels[recvRequest.getRankSrc()], byteBuffer);

        if(sendBytes != NIODeviceUtil.MESSAGE_OVERHEAD)
            throw new XxDevException("Rank "+NIODevice.myRank+"->sendRendezvousACK: Sent <"+sendBytes+"> of <"+NIODeviceUtil.MESSAGE_OVERHEAD+"> bytes");

        NIOByteBufferPool.putByteBuffer(NIOByteBufferPool.BYTE_BUFFER_RENDEZVOUS_CONTROL_ACK_MESSAGE);

        if(TRACE)
            LOG.log(Level.TRACE, "Rendezvous acknowledgement sent: rank=" + NIODevice.myRank + ", dst=" + recvRequest.getRankSrc() + ", tag=" + recvRequest.getTag()
                    + ", context=" + recvRequest.getContext() + ", bytes=" + recvRequest.getDataSize() + ", index=" + recvRequest.getIndexReceiveMap());
    }

    static NIORecvRequest checkRendezvousACK(SocketChannel socketChannel)  throws XxDevException
    {
        /* The header was received with the message type: see readMessageStart() */
        /* Getting the fields of the message header */
        int rankSrc = header[0];
        int tag = header[1];
        int context = header[2];
        int dataSize = header[3];
        int indexReceiveMap = header[4];
        int numObjects = header[5];

        /* Looking if this request has been posted or not */
        NIORecvRequest recvRequest;
        int position = -1;
        try
        {
            NIODevice.semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        position = NIODevice.postedReceiveQueue.indexOf(new NIORecvRequest(rankSrc, tag, context));
        /*
         * 1) There is a matching receive request posted in the postedReceiveQueue: return receive request
         * 2) There is no matching receive request posted in the postedReceiveQueue, adding one to arrivedReceiveQueue and return null
         */
        if(position != -1)
        {
            if(TRACE)
                LOG.log(Level.TRACE, "Rendezvous start received: rank=" + NIODevice.myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context
                        + ", bytes=" + dataSize + ", match=posted receive");

            /* 1) There is a matching receive request posted in the postedReceiveQueue: return receive request */
            recvRequest = NIODevice.postedReceiveQueue.get(position);
            recvRequest.setMessageType(NIODeviceUtil.RENDEZVOUS_MESSAGE);

            /* Removing the receive request from the postedReceiveQueue and storing it in the receive Map */
            NIODevice.postedReceiveQueue.remove(position);
            recvRequest.setRankSrc(rankSrc);
            recvRequest.setTag(tag);
            recvRequest.setDataSize(dataSize);
            int index = NIODeviceUtil.getNextRecvCounter();
            recvRequest.setIndexReceiveMap(index);
            /* Storing the receive request in the receive Map */
            NIODevice.receiveMap.put(index, recvRequest);
        }
        else
        {
            /* 2) There is no matching receive request posted in the postedReceiveQueue, adding one to arrivedReceiveQueue and return null */
            if(TRACE)
                LOG.log(Level.TRACE, "Rendezvous start received: rank=" + NIODevice.myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context
                        + ", bytes=" + dataSize + ", match=none, queued as an unexpected message");

            recvRequest =  new NIORecvRequest(rankSrc, NIODevice.myRank, tag, context, dataSize, NIODeviceUtil.RENDEZVOUS_MESSAGE);
            recvRequest.setNumObjects(numObjects);
            NIODevice.arrivedReceiveQueue.add(recvRequest);
            recvRequest = null;
        }

        NIODevice.semaphore.release();

        return recvRequest;
    }

    static void sendRendezvousMessage(SocketChannel socketChannel, SelectionKey key) throws XxDevException
    {
        /* The header was received with the message type: see readMessageStart() */
        /* Getting the fields of the message header */
        int rankSrc = header[0];
        int tag = header[1];
        int context = header[2];
        int dataSize = header[3];
        int indexReceiveMap = header[4];

        if(TRACE)
            LOG.log(Level.TRACE, "Rendezvous acknowledgement received: rank=" + NIODevice.myRank + ", src=" + rankSrc + ", tag=" + tag + ", context=" + context
                    + ", bytes=" + dataSize + ", index=" + indexReceiveMap);

        int position = -1;

        try
        {
            NIODevice.semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        position = NIODevice.postedSendRendezvousQueue.indexOf(new NIOSendRequest(rankSrc, tag, context));

        if(position == -1)
            throw new XxDevException("Rank "+NIODevice.myRank+"->sendRendezvousMessage: sendRequest sender<"+NIODevice.myRank+"> receiver<"+rankSrc+"> " +
                "tag<"+tag+"> context<"+context+"> dataSize<"+dataSize+"> index<"+indexReceiveMap+"> not found in postedSendRendezvousQueue!");

        /*
         * The ACK does not say which send it answers, only the source, tag and context. The receiver answers the starts of those in the order that they arrived, which is the
         * order of the sends, so the first request of the queue is the one, and it leaves the queue now: if it stayed until its data had been sent, the next ACK of the same
         * source, tag and context would find it again and the receive would get the data of another message.
         */
        NIOSendRequest sendRequest = NIODevice.postedSendRendezvousQueue.remove(position);
        NIODevice.semaphore.release();

        /* Sending the rendezvous data */
        NIODevice.rendezvousSenders.send(sendRequest, indexReceiveMap);
    }

    /**
     * Sends the data of a rendezvous message: the header and then the data, which is copied from the array of the user to the buffer of the
     * thread and written to the channel a chunk at a time. A write returns when the operating system has copied the chunk to the buffer of the
     * socket, so the next chunk is copied while the network sends the previous one. The receiver sees the same bytes as with a single write: the
     * header and the data. The channel stays locked until the last byte, or a send of another thread could write between two chunks.
     */
    static void sendRendezvousData(NIOSendRequest sendRequest, int indexReceiveQueue)
    {
        final int rankDst = sendRequest.getRankDst();
        final SocketChannel channel = NIODevice.writableChannels[rankDst];

        /* What is sent: the array of the user, or the serialized objects as bytes */
        final boolean objects = sendRequest.getDatatype() == DeviceUtil.OBJECT_TYPE;
        final Object source = objects ? sendRequest.getSerializedBuffer() : sendRequest.getBuffer();
        final int sourceOffset = objects ? 0 : sendRequest.getOffset();
        final int sourceCount = objects ? sendRequest.getSerializedBuffer().length : sendRequest.getCount();
        final int sourceType = objects ? DeviceUtil.BYTE_TYPE : sendRequest.getDatatype();
        final int elementSize = DeviceUtil.getDatatypeSize(sourceType);
        final int chunkElements = Math.max(1, RNDZV_CHUNK_SIZE / elementSize);

        final int totalSize = NIODeviceUtil.MESSAGE_OVERHEAD + sendRequest.getDataSize();
        final ByteBuffer byteBuffer = NIOByteBufferPool.getRendezvousChunkBuffer(chunkElements * elementSize);
        final Semaphore writeSemaphore = NIODevice.writeLocks[rankDst];
        int sendBytes = 0;

        try
        {
            writeSemaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        try
        {
            /* The header goes with the first chunk */
            NIODeviceUtil.copyHeader2ByteBuffer(NIODevice.myRank, sendRequest.getTag(), sendRequest.getContext(), sendRequest.getDataSize(), indexReceiveQueue, 0, NIODeviceUtil.RNDZV_DATA, byteBuffer);

            int done = 0;

            do
            {
                final int elements = Math.min(chunkElements, sourceCount - done);
                final int start = byteBuffer.position();

                NIODeviceUtil.copyData2ByteBuffer(source, sourceOffset + done, elements, sourceType, byteBuffer);

                /* The copy of an int, float... array does not move the position of the buffer */
                byteBuffer.position(0).limit(start + elements * elementSize);
                sendBytes += NIODeviceUtil.writeFully(channel, byteBuffer);
                byteBuffer.clear();
                done += elements;
            }
            while(done < sourceCount);
        }
        finally
        {
            writeSemaphore.release();
        }

        if(sendBytes != totalSize)
            throw new XxDevException("Rank "+NIODevice.myRank+"->sendRendezvousData: Sent <"+sendBytes+"> of <"+totalSize+"> bytes");

        NIODeviceUtil.completeNIOSendRequest(sendRequest);

        if(TRACE)
            LOG.log(Level.TRACE, "Rendezvous data sent: rank=" + NIODevice.myRank + ", dst=" + sendRequest.getRankDst() + ", tag=" + sendRequest.getTag()
                    + ", context=" + sendRequest.getContext() + ", bytes=" + sendRequest.getDataSize());
    }

    static void recvRendezvousMessage(SocketChannel socketChannel, SelectionKey key) throws XxDevException
    {
        /* The header was received with the message type: see readMessageStart() */
        /* Getting the fields of the message header */
        int rankSrc = header[0];
        int tag = header[1];
        int context = header[2];
        int dataSize = header[3];
        int indexReceiveMap = header[4];
        NIORecvRequest recvRequest = null;

        /* Find the matching receive request */
        try
        {
            NIODevice.semaphore.acquire();
            recvRequest = NIODevice.receiveMap.remove(indexReceiveMap);
            NIODevice.semaphore.release();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        if (recvRequest == null)
            throw new XxDevException("Rank "+NIODevice.myRank+"->recvRendezvousMessage: sender<"+rankSrc+"> receiver<"+NIODevice.myRank+"> " +
                    "tag<"+tag+"> context<"+context+"> dataSize<"+dataSize+"> index<"+indexReceiveMap+"> not found in receiveMap!");

        /* Receiving the rendezvous data */
        NIODeviceUtil.recvRendezvousData(recvRequest, socketChannel);
    }

    /**
     * Receives the data of a rendezvous message into the receive that matches it. The data of the primitive types is read a chunk at a time
     * and copied to the array of the user as it arrives; the objects need the whole message to be deserialized.
     */
    static void recvRendezvousData(NIORecvRequest recvRequest, SocketChannel socketChannel)
    {
        if(recvRequest.getDatatype() == DeviceUtil.OBJECT_TYPE)
            NIODeviceUtil.recvRendezvousObjects(recvRequest, socketChannel);
        else
            NIODeviceUtil.recvRendezvousChunks(recvRequest, socketChannel);

        if(TRACE)
            LOG.log(Level.TRACE, "Rendezvous data received: rank=" + NIODevice.myRank + ", src=" + recvRequest.getRankSrc() + ", tag=" + recvRequest.getTag()
                    + ", context=" + recvRequest.getContext() + ", bytes=" + recvRequest.getDataSize());
    }

    private static void recvRendezvousObjects(NIORecvRequest recvRequest, SocketChannel socketChannel)
    {
        ByteBuffer byteBuffer = NIOByteBufferPool.getByteBufferFromPool(recvRequest.getDataSize());

        byteBuffer.position(0).limit(recvRequest.getDataSize());
        int recvBytes = NIODeviceUtil.recv(recvRequest.getRankSrc(), socketChannel, byteBuffer);

        if(recvBytes != recvRequest.getDataSize())
            throw new XxDevException("Rank "+NIODevice.myRank+"->recvRendezvousData: Bad received data <"+recvBytes+"> of <"+recvRequest.getDataSize()+"> bytes");

        recvRequest.setByteBuffer(byteBuffer);
        NIODeviceUtil.completeNIORecvRequest(recvRequest);
        NIOByteBufferPool.putByteBufferInPool(byteBuffer);
    }

    /**
     * The elements that do not fit in the receive are read and dropped, so that the next message of the channel starts where it must; the
     * request then completes with the truncation error, with the elements that fit.
     */
    private static void recvRendezvousChunks(NIORecvRequest recvRequest, SocketChannel socketChannel)
    {
        final int dataSize = recvRequest.getDataSize();
        final int datatype = recvRequest.getDatatype();
        final int elementSize = DeviceUtil.getDatatypeSize(datatype);
        final int room = recvRequest.getCount();
        final int elements = dataSize / elementSize;
        final int copied = Math.min(elements, room);
        final XxDevException error = elements > room ? truncated(recvRequest, "<"+elements+"> elements", room) : null;

        final ByteBuffer byteBuffer = NIOByteBufferPool.getRendezvousChunkBuffer(RNDZV_CHUNK_SIZE);
        final Semaphore readSemaphore = NIODevice.readLocks[recvRequest.getRankSrc()];

        try
        {
            readSemaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        try
        {
            int remaining = dataSize;
            int done = 0;

            while(remaining > 0)
            {
                final int bytes = Math.min(RNDZV_CHUNK_SIZE, remaining);

                byteBuffer.clear().limit(bytes);
                int recvBytes = NIODeviceUtil.recv(socketChannel, byteBuffer);

                if(recvBytes != bytes)
                    throw new XxDevException("Rank "+NIODevice.myRank+"->recvRendezvousData: Bad received data <"+recvBytes+"> of <"+bytes+"> bytes");

                byteBuffer.flip();
                final int count = Math.min(bytes / elementSize, copied - done);

                if(count > 0)
                {
                    NIODeviceUtil.copyByteBuffer2Data(byteBuffer, recvRequest.getBuffer(), recvRequest.getOffset() + done, count, datatype);
                    done += count;
                }

                remaining -= bytes;
            }
        }
        finally
        {
            readSemaphore.release();
        }

        recvRequest.setCount(copied);
        NIODeviceUtil.finishNIORecvRequest(recvRequest, error, 0);
    }

    static void completeNIORecvRequest(NIORecvRequest recvRequest)
    {
        int numObjects=0;
        int room = recvRequest.getCount();
        XxDevException error = null;

        /* Copying data from request buffer to the user buffer */
        recvRequest.getByteBuffer().flip();

        if(recvRequest.getDatatype() != DeviceUtil.OBJECT_TYPE)
        {
            int count = recvRequest.getDataSize() / (DeviceUtil.getDatatypeSize(recvRequest.getDatatype()));

            if(count > room)
            {
                error = truncated(recvRequest, "<"+count+"> elements", room);
                count = room;
            }

            recvRequest.setCount(count);
            NIODeviceUtil.copyByteBuffer2Data(recvRequest.getByteBuffer(), recvRequest.getBuffer(), recvRequest.getOffset(), recvRequest.getCount(), recvRequest.getDatatype());
        }
        else
        {
            byte[] serializedBuffer = new byte[recvRequest.getByteBuffer().limit()];
            NIODeviceUtil.copyByteBuffer2Data(recvRequest.getByteBuffer(), serializedBuffer, 0, serializedBuffer.length, DeviceUtil.BYTE_TYPE);
            recvRequest.setSerializedBuffer(serializedBuffer);
            boolean[] tooLong = new boolean[1];
            numObjects = DeviceUtil.Deserialize(recvRequest.getSerializedBuffer(), recvRequest.getBuffer(), recvRequest.getOffset(), recvRequest.getCount(), tooLong);

            if(tooLong[0])
                error = truncated(recvRequest, "more than <"+room+"> objects", room);

            if(TRACE)
                LOG.log(Level.TRACE, "Objects received: rank=" + NIODevice.myRank + ", src=" + recvRequest.getRankSrc() + ", tag=" + recvRequest.getTag()
                        + ", objects=" + numObjects + ", bytes=" + serializedBuffer.length);
        }

        NIODeviceUtil.finishNIORecvRequest(recvRequest, error, numObjects);
    }

    private static XxDevTruncateException truncated(NIORecvRequest recvRequest, String size, int room)
    {
        return new XxDevTruncateException("Rank "+NIODevice.myRank+": message truncated: the message from rank <"+recvRequest.getRankSrc()+"> " +
                "with tag <"+recvRequest.getTag()+"> has "+size+", but the receive has room for <"+room+"> elements");
    }

    /** The receive is done: it keeps the error (if any), its status says what arrived, and the thread that waits for it goes on. */
    static void finishNIORecvRequest(NIORecvRequest recvRequest, XxDevException error, int numObjects)
    {
        recvRequest.setError(error);
        recvRequest.setStatus(new Status(recvRequest.getRankSrc(), recvRequest.getTag(), recvRequest.getDataSize(), numObjects));
        recvRequest.notifyMe();
    }

    /* Used for completing a send request */
    static void completeNIOSendRequest(NIOSendRequest sendRequest)
    {
        sendRequest.setStatus(new Status(NIODevice.myRank, sendRequest.getTag(), sendRequest.getDataSize()));
        sendRequest.notifyMe();
    }

    /* Used for local sending */
    static void localSend(NIOSendRequest sendRequest)
    {
        NIORecvRequest recvRequest = null;
        int numObjects = 0;

        try
        {
            NIODevice.semaphore.acquire();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }

        int position = NIODevice.postedReceiveQueue.indexOf(new NIORecvRequest(NIODevice.myRank, sendRequest.getTag(), sendRequest.getContext()));

        if (position != -1)
        {
            if(TRACE)
                LOG.log(Level.TRACE, "Local send matched a posted receive: rank=" + NIODevice.myRank + ", tag=" + sendRequest.getTag() + ", context=" + sendRequest.getContext()
                        + ", bytes=" + sendRequest.getDataSize());

            recvRequest = NIODevice.postedReceiveQueue.get(position);

            int room = recvRequest.getCount();
            boolean tooLong = false;

            if(sendRequest.getDatatype() != DeviceUtil.OBJECT_TYPE)
            {
                /* Copying the send buffer to the receive buffer: only what fits */
                int count = sendRequest.getCount();

                if(count > room)
                {
                    tooLong = true;
                    count = room;
                }

                System.arraycopy(sendRequest.getBuffer(), sendRequest.getOffset(), recvRequest.getBuffer(), recvRequest.getOffset(), count);
            }
            else
            {
                boolean[] objectsTooLong = new boolean[1];
                numObjects = DeviceUtil.Deserialize(sendRequest.getSerializedBuffer(), recvRequest.getBuffer(), recvRequest.getOffset(), recvRequest.getCount(), objectsTooLong);
                tooLong = objectsTooLong[0];
            }

            recvRequest.setRankSrc(NIODevice.myRank);
            recvRequest.setTag(sendRequest.getTag());
            recvRequest.setDataSize(sendRequest.getDataSize());

            if(tooLong)
                recvRequest.setError(truncated(recvRequest, sendRequest.getDatatype() != DeviceUtil.OBJECT_TYPE ? "<"+sendRequest.getCount()+"> elements" : "more than <"+room+"> objects", room));

            NIODevice.postedReceiveQueue.remove(position);
            recvRequest.setStatus(new Status(recvRequest.getRankSrc(), recvRequest.getTag(), recvRequest.getDataSize(), numObjects));
            recvRequest.notifyMe();
            NIODeviceUtil.completeNIOSendRequest(sendRequest);
        }
        else
        {
            if(TRACE)
                LOG.log(Level.TRACE, "Local send queued as an unexpected message: rank=" + NIODevice.myRank + ", tag=" + sendRequest.getTag() + ", context=" + sendRequest.getContext()
                        + ", bytes=" + sendRequest.getDataSize());

            recvRequest = new NIORecvRequest(NIODevice.myRank, NIODevice.myRank, sendRequest.getTag(), sendRequest.getContext(), null, sendRequest.getOffset(), sendRequest.getCount(), sendRequest.getDatatype(), sendRequest.getDataSize());
            recvRequest.setSendRequest(sendRequest);
            recvRequest.setNumObjects(numObjects(sendRequest));

            /* We post it here in the arrivedReceiveQueue */
            NIODevice.arrivedReceiveQueue.add(recvRequest);
        }
        NIODevice.semaphore.release();
    }

    /* Used for local receiving */
    static void localRecv(NIORecvRequest recvRequest) throws XxDevException
    {
        if(TRACE)
            LOG.log(Level.TRACE, "Local receive matched an unexpected message: rank=" + NIODevice.myRank + ", tag=" + recvRequest.getTag() + ", context=" + recvRequest.getContext()
                    + ", bytes=" + recvRequest.getDataSize());

        NIOSendRequest sendRequest = recvRequest.getSendRequest();;
        int numObjects = 0;

        if(sendRequest == null)
            throw new XxDevException("Rank "+NIODevice.myRank+"->localRecv: Send request is null!!");

        int room = recvRequest.getCount();
        boolean tooLong = false;

        if(sendRequest.getDatatype() != DeviceUtil.OBJECT_TYPE)
        {
            /* Copying the send buffer to the receive buffer: the elements that were sent, if they fit */
            int count = sendRequest.getCount();

            if(count > room)
            {
                tooLong = true;
                count = room;
            }

            System.arraycopy(recvRequest.getSendRequest().getBuffer(), recvRequest.getSendRequest().getOffset(), recvRequest.getBuffer(), recvRequest.getOffset(), count);
        }
        else
        {
            boolean[] objectsTooLong = new boolean[1];
            numObjects = DeviceUtil.Deserialize(recvRequest.getSendRequest().getSerializedBuffer(), recvRequest.getBuffer(), recvRequest.getOffset(), recvRequest.getCount(), objectsTooLong);
            tooLong = objectsTooLong[0];
        }

        recvRequest.setRankSrc(recvRequest.getSendRequest().getRankDst());
        recvRequest.setTag(recvRequest.getSendRequest().getTag());
        recvRequest.setDataSize(recvRequest.getSendRequest().getDataSize());

        if(tooLong)
            recvRequest.setError(truncated(recvRequest, sendRequest.getDatatype() != DeviceUtil.OBJECT_TYPE ? "<"+sendRequest.getCount()+"> elements" : "more than <"+room+"> objects", room));

        NIODeviceUtil.completeNIOSendRequest(recvRequest.getSendRequest());
        recvRequest.setStatus(new Status(recvRequest.getRankSrc(), recvRequest.getTag(), recvRequest.getDataSize(), numObjects));
        recvRequest.notifyMe();
    }

    static void copyData2ByteBuffer(Object buf, int offset, int count, int datatype, ByteBuffer byteBuffer) throws XxDevException
    {
        if (datatype == DeviceUtil.BYTE_TYPE)
            byteBuffer.put((byte [])buf, offset, count);

        /* There is not view as boolean */
        else if (datatype == DeviceUtil.BOOLEAN_TYPE)
        {
            boolean [] booleanArray = (boolean [])buf;
            for (int i = offset; i < offset + count; i++)
                byteBuffer.put(booleanArray[i]?(byte)1:(byte)0);
        }
        else if (datatype == DeviceUtil.INTEGER_TYPE) byteBuffer.asIntBuffer().put((int [])buf, offset, count);
        else if (datatype == DeviceUtil.FLOAT_TYPE) byteBuffer.asFloatBuffer().put((float [])buf, offset, count);
        else if (datatype == DeviceUtil.SHORT_TYPE) byteBuffer.asShortBuffer().put((short [])buf, offset, count);
        else if (datatype == DeviceUtil.CHAR_TYPE) byteBuffer.asCharBuffer().put((char [])buf, offset, count);
        else if (datatype == DeviceUtil.LONG_TYPE) byteBuffer.asLongBuffer().put((long [])buf, offset, count);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) byteBuffer.asDoubleBuffer().put((double [])buf, offset, count);
        else throw new XxDevException("Rank "+NIODevice.myRank+"->copyData2ByteBuffer: Primitive data type specified unkown!!");
    }

    static void copyByteBuffer2Data(ByteBuffer byteBuffer, Object buf, int offset, int count, int datatype) throws XxDevException
    {
        if (datatype == DeviceUtil.BYTE_TYPE)
            byteBuffer.get((byte [])buf, offset, count);

        /* There is not view as boolean */
        else if (datatype == DeviceUtil.BOOLEAN_TYPE)
        {
            boolean [] booleanArray = (boolean [])buf;
            byte [] byteArray = new byte[count];
            byteBuffer.get(byteArray);

            for (int i = 0; i < count; i++)
                booleanArray[offset + i] = (byteArray[i] == 1);
        }
        else if (datatype == DeviceUtil.INTEGER_TYPE) byteBuffer.asIntBuffer().get((int [])buf, offset, count);
        else if (datatype == DeviceUtil.FLOAT_TYPE) byteBuffer.asFloatBuffer().get((float [])buf, offset, count);
        else if (datatype == DeviceUtil.SHORT_TYPE) byteBuffer.asShortBuffer().get((short [])buf, offset, count);
        else if (datatype == DeviceUtil.CHAR_TYPE) byteBuffer.asCharBuffer().get((char [])buf, offset, count);
        else if (datatype == DeviceUtil.LONG_TYPE) byteBuffer.asLongBuffer().get((long [])buf, offset, count);
        else if (datatype == DeviceUtil.DOUBLE_TYPE) byteBuffer.asDoubleBuffer().get((double [])buf, offset, count);
        else throw new XxDevException("Rank "+NIODevice.myRank+"->copyByteBuffer2Data: Primitive data type specified unkown!!");
    }

    static int send(int rankDst, SocketChannel socketChannel, ByteBuffer byteBuffer) throws XxDevException
    {
        int bytes=0;

        Semaphore writeSemaphore = NIODevice.writeLocks[rankDst];

        try
        {
            writeSemaphore.acquire();
            bytes = NIODeviceUtil.writeFully(socketChannel, byteBuffer);
            writeSemaphore.release();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }
        return bytes;
    }

    /** Writes everything that is left in the buffer; the caller holds the write lock of the channel. Returns the bytes written. */
    static int writeFully(SocketChannel socketChannel, ByteBuffer byteBuffer) throws XxDevException
    {
        int bytes=0;
        int temp=0;

        try
        {
            while (byteBuffer.hasRemaining())
            {
                if((temp=socketChannel.write(byteBuffer)) == -1)
                    throw new ClosedChannelException();

                bytes+=temp;
            }
        }
        catch (ClosedChannelException cce)
        {
            throw new XxDevException(cce);
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
        return bytes;
    }

    static int recv(int rankSrc, SocketChannel socketChannel, ByteBuffer byteBuffer) throws XxDevException
    {
        int bytes=0;
        int temp=0;

        Semaphore readSemaphore = NIODevice.readLocks[rankSrc];

        try
        {
            readSemaphore.acquire();

            while (byteBuffer.hasRemaining())
            {
                if((temp=socketChannel.read(byteBuffer)) == -1)
                    throw new ClosedChannelException();

                bytes+=temp;
            }
               readSemaphore.release();
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }
        catch (ClosedChannelException cce)
        {
            throw new XxDevException(cce);
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
        return bytes;
    }

    static int recv(SocketChannel socketChannel, ByteBuffer byteBuffer) throws XxDevException
    {
        int bytes=0;
        int temp=0;

        try
        {
            while (byteBuffer.hasRemaining())
            {
                if((temp=socketChannel.read(byteBuffer)) == -1)
                    throw new ClosedChannelException();

                bytes+=temp;
            }
        }
        catch (ClosedChannelException cce)
        {
            throw new XxDevException(cce);
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
        return bytes;
    }

    /** The number of objects that a message tells in its header: only a message of objects does. */
    static int numObjects(NIOSendRequest sendRequest)
    {
        return sendRequest.getDatatype() == DeviceUtil.OBJECT_TYPE ? sendRequest.getCount() : 0;
    }

    static void copyHeader2ByteBuffer(int rankSrc, int tag, int context, int dataSize, int indexReceiveMap, int numObjects, int messageType, ByteBuffer byteBuffer)
    {
        byteBuffer.putInt(messageType);
        byteBuffer.putInt(rankSrc);
        byteBuffer.putInt(tag);
        byteBuffer.putInt(context);
        byteBuffer.putInt(dataSize);
        byteBuffer.putInt(indexReceiveMap);
        byteBuffer.putInt(numObjects);
    }

    /**
     * Receives the type and the header of the next message of a channel with one read (they are always sent together), leaves the fields of the header
     * in {@code header} for the method that handles the message, and returns the type. Only the thread that holds the right to progress calls it (see {@link NIOProgress}).
     *
     * @param byteBuffer a buffer of at least MESSAGE_OVERHEAD bytes
     * @throws XxDevException if the peer closed the channel or it failed
     */
    static int readMessageStart(SocketChannel socketChannel, ByteBuffer byteBuffer) throws XxDevException
    {
        byteBuffer.position(0).limit(NIODeviceUtil.MESSAGE_OVERHEAD);
        int recvBytes = NIODeviceUtil.recv(socketChannel, byteBuffer);

        if(recvBytes != NIODeviceUtil.MESSAGE_OVERHEAD)
            throw new XxDevException("Rank "+NIODevice.myRank+"->readMessageStart: Bad received message type and header <"+recvBytes+"> of <"+NIODeviceUtil.MESSAGE_OVERHEAD+"> bytes");

        byteBuffer.flip();
        int messageType = byteBuffer.getInt();

        for(int i=0;i<NIODeviceUtil.HEADER_NUM_FIELDS;i++)
            NIODeviceUtil.header[i] = byteBuffer.getInt();

        return messageType;
    }

    /** A field of the header that readMessageStart() received last. */
    static int headerField(int index)
    {
        return NIODeviceUtil.header[index];
    }

    static synchronized int getNextRecvCounter()
    {
        return NIODeviceUtil.recvCounter++;
    }

    /**
     * The size in bytes that the value of SO_SNDBUF or SO_RCVBUF asks for. Absent, blank or 0 mean "leave it to the operating system", and so does a
     * value that is not a number or is under {@value #MIN_SOCKET_BUFFER_SIZE} (it is reported).
     */
    /** The value of CONNECT_TIMEOUT: a number of seconds from 1 to 86400, or the default if it is not valid. */
    static int parseConnectTimeout(String value)
    {
        if(value == null || value.isBlank())
            return DEFAULT_CONNECT_TIMEOUT_SECONDS;

        try
        {
            int seconds = Integer.parseInt(value.trim());

            if(seconds >= 1 && seconds <= MAX_CONNECT_TIMEOUT_SECONDS)
                return seconds;
        }
        catch(NumberFormatException e)
        {
            // the warning below
        }

        LOG.log(Level.WARNING, () -> "Invalid " + CONNECT_TIMEOUT_PARAMETER + " ignored: rank=" + NIODevice.myRank + ", value=" + value + ", used=" + DEFAULT_CONNECT_TIMEOUT_SECONDS);
        return DEFAULT_CONNECT_TIMEOUT_SECONDS;
    }

    static int parseBufferSize(String parameter, String value)
    {
        if(value == null || value.isBlank())
            return 0;

        try
        {
            int bytes = Integer.parseInt(value.trim());

            if(bytes == 0)
                return 0;

            if(bytes >= MIN_SOCKET_BUFFER_SIZE)
                return bytes;
        }
        catch(NumberFormatException e)
        {
            /* reported below */
        }

        LOG.log(Level.WARNING, () -> "Invalid " + parameter + " ignored, the operating system sizes the buffer: value=" + value + ", minimum=" + MIN_SOCKET_BUFFER_SIZE);
        return 0;
    }

    /** Sets the buffers of a connected socket as configured; the ones that are not configured stay as the operating system sizes them. */
    static void configureSocketBuffers(Socket socket) throws SocketException
    {
        if(NIODeviceUtil.SEND_BUFFER_SIZE > 0)
            socket.setSendBufferSize(NIODeviceUtil.SEND_BUFFER_SIZE);

        if(NIODeviceUtil.RECV_BUFFER_SIZE > 0)
            socket.setReceiveBufferSize(NIODeviceUtil.RECV_BUFFER_SIZE);
    }

    /**
     * Polling must not take a processor away from a rank that computes, nor from what else the node needs while the ranks compute (the network
     * processing of the operating system, the compiler and the collector of the JVM). It is allowed while the ranks use at most half of the processors.
     * NPB CG with 16 ranks per node on 20 processors, with the progress driver, ran 11% slower with SPIN_TIME_US=300 and 32% slower with 1000, and used
     * 18% and 41% more CPU, than without polling; with 8 ranks per node it ran 12% and 15% faster than before the driver.
     */
    static boolean pollingAllowed(int ranksOnNode, int processors)
    {
        return (long) ranksOnNode * 2 <= processors;
    }

    static void readConfigurationFile()
    {
        String value;

        NIODeviceUtil.SEND_BUFFER_SIZE = parseBufferSize(NIODeviceUtil.SEND_BUFFER_SIZE_PARAMETER, NIODevice.properties.get(NIODeviceUtil.SEND_BUFFER_SIZE_PARAMETER));
        NIODeviceUtil.RECV_BUFFER_SIZE = parseBufferSize(NIODeviceUtil.RECV_BUFFER_SIZE_PARAMETER, NIODevice.properties.get(NIODeviceUtil.RECV_BUFFER_SIZE_PARAMETER));

        NIODeviceUtil.CONNECT_TIMEOUT_SECONDS = parseConnectTimeout(NIODevice.properties.get(NIODeviceUtil.CONNECT_TIMEOUT_PARAMETER));

        value = NIODevice.properties.get(NIODeviceUtil.PROGRESS_DRIVER_PARAMETER);
        if(value!=null && !value.isBlank())
            NIOProgress.ENABLED = Boolean.parseBoolean(value.trim());

        value = NIODevice.properties.get(NIODeviceUtil.SPIN_TIME_PARAMETER);
        if(value!=null && !value.isBlank())
        {
            try
            {
                long micros = Long.parseLong(value.trim());
                if(micros > 0)
                    NIODeviceUtil.SPIN_NANOS = micros * 1000L;
            }
            catch(NumberFormatException e)
            {
                final String invalid = value;
                LOG.log(Level.WARNING, () -> "Invalid " + NIODeviceUtil.SPIN_TIME_PARAMETER + " ignored: rank=" + NIODevice.myRank + ", value=" + invalid);
            }
        }

        /*
         * Only the thread of the user polls, in iwait(), and the selector thread blocks. Each rank has one polling thread that needs a processor of its own
         * while it waits, and the rank itself needs another one to compute, so with more than half as many ranks as processors on the node polling steals
         * the time of the ranks that compute (NPB CG with 16 ranks on 20 processors ran 1.33 times slower than without polling).
         */
        if(NIODeviceUtil.SPIN_NANOS > 0)
        {
            final int ranksOnNode = NIODevice.ranksOnMyNode();
            final int processors = Runtime.getRuntime().availableProcessors();

            if(!pollingAllowed(ranksOnNode, processors))
            {
                NIODeviceUtil.SPIN_NANOS = 0;
                LOG.log(Level.INFO, () -> "Polling disabled, the node has more than half as many ranks as processors: rank=" + NIODevice.myRank + ", ranksOnNode=" + ranksOnNode + ", processors=" + processors);
            }
        }

        LOG.log(Level.DEBUG, () -> "Socket buffer sizes: rank=" + NIODevice.myRank + ", sendBytes=" + NIODeviceUtil.SEND_BUFFER_SIZE + ", receiveBytes=" + NIODeviceUtil.RECV_BUFFER_SIZE
                + ", spinNanos=" + NIODeviceUtil.SPIN_NANOS);
    }
}
