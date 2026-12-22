package es.udc.gac.fastmpj.xxdev.niodev;

import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.Semaphore;

import es.udc.gac.fastmpj.xxdev.XxDevException;

class NIOByteBufferPool
{
    private static final System.Logger LOG = System.getLogger(NIOByteBufferPool.class.getName());

    /* ByteBuffer types */
    static final int BYTE_BUFFER_MESSAGE_TYPE = 0;
    static final int BYTE_BUFFER_EAGER_SEND_MESSAGE = 2;
    static final int BYTE_BUFFER_EAGER_RECEIVE_MESSAGE = 3;
    static final int BYTE_BUFFER_RENDEZVOUS_CONTROL_START_MESSAGE = 4;
    static final int BYTE_BUFFER_RENDEZVOUS_CONTROL_ACK_MESSAGE = 5;

    /* Used for receiving the message type and the message header with one read */
    private static ByteBuffer messageTypeBuffer = ByteBuffer.allocateDirect(NIODeviceUtil.MESSAGE_OVERHEAD);
    /* This semaphore is used to hold lock on messageTypeBuffer */
    private static Semaphore messageTypeBufferSemaphore = new Semaphore(1);

    /* Used for sending eager messages  */
    private static ByteBuffer eagerSendByteBuffer = ByteBuffer.allocateDirect(NIODevice.psl+NIODeviceUtil.MESSAGE_OVERHEAD);
    /* This semaphore is used to hold lock on eagerSendByteBuffer */
    private static Semaphore eagerSendByteBufferSemaphore = new Semaphore(1);

    /* Used for receiving eager messages with already posted receive requests */
    private static ByteBuffer eagerReceiveByteBuffer = ByteBuffer.allocateDirect(NIODevice.psl+NIODeviceUtil.MESSAGE_OVERHEAD);
    /* This semaphore is used to hold lock on eagerReceiveByteBuffer */
    private static Semaphore eagerReceiveByteBufferSemaphore = new Semaphore(1);

    /* Used for sending rendezvous control START messages  */
    private static ByteBuffer rendezvousControlStartByteBuffer = ByteBuffer.allocateDirect(NIODeviceUtil.MESSAGE_OVERHEAD);
    /* This semaphore is used to hold lock on rendezvousControlStartByteBuffer */
    private static Semaphore rendezvousControlStartByteBufferSemaphore = new Semaphore(1);

    /* Used for sending rendezvous control ACK messages  */
    private static ByteBuffer rendezvousControlAckByteBuffer = ByteBuffer.allocateDirect(NIODeviceUtil.MESSAGE_OVERHEAD);
    /* This semaphore is used to hold lock on rendezvousControlAckByteBuffer */
    private static Semaphore rendezvousControlAckByteBufferSemaphore = new Semaphore(1);

    /*
     * Used by a thread that sends or receives the data of a rendezvous message a chunk at a time (the sender also puts the header of the
     * message in front of the first chunk). Each thread has its own, so the sends to different ranks do not wait for each other.
     */
    private static final ThreadLocal<ByteBuffer> rendezvousChunkByteBuffer = new ThreadLocal<>();

    /**
     * The buffer for the message type and header. The selector thread holds its permit while it lives; whoever holds the right to progress (see
     * {@link NIOProgress}) uses it, one at a time.
     */
    static ByteBuffer messageTypeBuffer()
    {
        return messageTypeBuffer;
    }

    /** The buffer of this thread for the chunks of a rendezvous message: it holds the header and {@code chunkBytes} of data. It is cleared. */
    static ByteBuffer getRendezvousChunkBuffer(int chunkBytes)
    {
        int capacity = NIODeviceUtil.MESSAGE_OVERHEAD + chunkBytes;
        ByteBuffer byteBuffer = rendezvousChunkByteBuffer.get();

        if(byteBuffer == null || byteBuffer.capacity() < capacity)
        {
            byteBuffer = ByteBuffer.allocateDirect(capacity);
            rendezvousChunkByteBuffer.set(byteBuffer);
        }

        return byteBuffer.clear();
    }

    /* A buffer of the pool and whether someone is using it */
    private static class PooledByteBuffer
    {
        final ByteBuffer byteBuffer;
        boolean inUse;

        PooledByteBuffer(ByteBuffer byteBuffer)
        {
            this.byteBuffer = byteBuffer;
        }
    }

    /*
     * Used for storing new created ByteBuffer. The selector thread and one thread per rendezvous transfer use it
     * at the same time, so every access to the list and to the inUse flags is synchronized on the class.
     */
    private static ArrayList<PooledByteBuffer> byteBufferPool = new ArrayList<>();

    static
    {
        byteBufferPool.add(new PooledByteBuffer(ByteBuffer.allocateDirect(NIODevice.psl+NIODeviceUtil.MESSAGE_OVERHEAD)));
        byteBufferPool.add(new PooledByteBuffer(ByteBuffer.allocateDirect(NIODevice.psl+NIODeviceUtil.MESSAGE_OVERHEAD)));
    }

    private NIOByteBufferPool(){}

    static ByteBuffer getByteBuffer(int type) throws XxDevException
    {
        try
        {
            switch(type)
            {
                case BYTE_BUFFER_MESSAGE_TYPE:
                {
                    NIOByteBufferPool.messageTypeBufferSemaphore.acquire();
                    messageTypeBuffer.clear();
                    return messageTypeBuffer;
                }
                case BYTE_BUFFER_EAGER_SEND_MESSAGE:
                {
                    NIOByteBufferPool.eagerSendByteBufferSemaphore.acquire();
                    eagerSendByteBuffer.clear();
                    return eagerSendByteBuffer;
                }
                case BYTE_BUFFER_EAGER_RECEIVE_MESSAGE:
                {
                    NIOByteBufferPool.eagerReceiveByteBufferSemaphore.acquire();
                    eagerReceiveByteBuffer.clear();
                    return eagerReceiveByteBuffer;
                }
                case BYTE_BUFFER_RENDEZVOUS_CONTROL_START_MESSAGE:
                {
                    NIOByteBufferPool.rendezvousControlStartByteBufferSemaphore.acquire();
                    rendezvousControlStartByteBuffer.clear();
                    return rendezvousControlStartByteBuffer;
                }
                case BYTE_BUFFER_RENDEZVOUS_CONTROL_ACK_MESSAGE:
                {
                    NIOByteBufferPool.rendezvousControlAckByteBufferSemaphore.acquire();
                    rendezvousControlAckByteBuffer.clear();
                    return rendezvousControlAckByteBuffer;
                }
                default: throw new XxDevException("Rank "+NIODevice.myRank+"->getByteBuffer: ByteBuffer type <"+type+"> unknown!!");
            }
        }
        catch (InterruptedException e)
        {
            throw new XxDevException(e);
        }
    }

    static void putByteBuffer(int type) throws XxDevException
    {
        switch(type)
        {
            case BYTE_BUFFER_MESSAGE_TYPE: messageTypeBufferSemaphore.release();break;
            case BYTE_BUFFER_EAGER_SEND_MESSAGE: eagerSendByteBufferSemaphore.release();break;
            case BYTE_BUFFER_EAGER_RECEIVE_MESSAGE: eagerReceiveByteBufferSemaphore.release();break;
            case BYTE_BUFFER_RENDEZVOUS_CONTROL_START_MESSAGE: rendezvousControlStartByteBufferSemaphore.release();break;
            case BYTE_BUFFER_RENDEZVOUS_CONTROL_ACK_MESSAGE: rendezvousControlAckByteBufferSemaphore.release();break;
            default: throw new XxDevException("Rank "+NIODevice.myRank+"->putByteBuffer: ByteBuffer type <"+type+"> unknown!!");
        }
    }

    static synchronized ByteBuffer getByteBufferFromPool(int size)
    {
        for(int i=0;i<byteBufferPool.size();i++)
        {
            PooledByteBuffer pooled = byteBufferPool.get(i);

            if(!pooled.inUse && pooled.byteBuffer.capacity() >= size)
            {
                pooled.inUse = true;
                pooled.byteBuffer.clear();
                return pooled.byteBuffer;
            }
        }

        PooledByteBuffer newPooled = new PooledByteBuffer(ByteBuffer.allocateDirect(size+NIODeviceUtil.MESSAGE_OVERHEAD));
        newPooled.inUse = true;
        byteBufferPool.add(newPooled);

        LOG.log(Level.DEBUG, () -> "Allocated a direct buffer for the pool: rank=" + NIODevice.myRank + ", bytes=" + newPooled.byteBuffer.capacity() + ", buffers=" + byteBufferPool.size());

        return newPooled.byteBuffer;
    }

    static synchronized void putByteBufferInPool(ByteBuffer byteBuffer) throws XxDevException
    {
        for(int i=0;i<byteBufferPool.size();i++)
        {
            PooledByteBuffer pooled = byteBufferPool.get(i);

            if(pooled.byteBuffer == byteBuffer)
            {
                pooled.inUse = false;
                return;
            }
        }
    }
}
