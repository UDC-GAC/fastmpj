package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectableChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.concurrent.locks.LockSupport;

import es.udc.gac.fastmpj.xxdev.XxDevException;

class NIOSelectorThread extends Thread
{
    private static final System.Logger LOG = System.getLogger(NIOSelectorThread.class.getName());

    private volatile boolean stop;

    NIOSelectorThread()
    {
        stop = false;
        setUncaughtExceptionHandler(new NIOThreadFailureHandler());
    }

    boolean stopping()
    {
        return stop;
    }

    void stopThread()
    {
        stop = true;
        /* It may be parked (see NIOProgress): it does not have to wait for the end of the park to see the flag */
        LockSupport.unpark(this);
    }

    @Override
    public void run()
    {
        LOG.log(Level.DEBUG, () -> "Selector thread started: rank=" + NIODevice.myRank);

        /* Shared with the threads that drive the progress: only the holder of that right may touch it, so it is not cleared here */
        ByteBuffer byteBuffer = NIOByteBufferPool.messageTypeBuffer();

        try
        {
            if(NIOProgress.ENABLED)
            {
                /* The thread that waits for a request may take the reading over (see NIOProgress) */
                while (!stop)
                    NIOProgress.backgroundRound(this, byteBuffer);
            }
            else
            {
                while (!stop && NIODevice.selector.select() > -1)
                    NIOSelectorThread.processSelectedKeys(byteBuffer);
            }
        }
        catch (Exception ioe)
        {
            throw new XxDevException(ioe);
        }

        LOG.log(Level.DEBUG, () -> "Selector thread exited: rank=" + NIODevice.myRank);
    }

    /**
     * Reads and processes the messages of the keys that a select() has selected. The caller holds the right to progress (the selector thread by itself
     * or the lock of {@link NIOProgress}): the state that this uses, such as {@code NIODeviceUtil.header} and the buffer of the message type, is its own.
     */
    static void processSelectedKeys(ByteBuffer byteBuffer) throws IOException
    {
        Iterator<SelectionKey> iter = NIODevice.selector.selectedKeys().iterator();
        SelectionKey key = null;
        SelectableChannel keyChannel = null;

        while (iter.hasNext())
        {
            key = iter.next();
            iter.remove();
            keyChannel = key.channel();

            /* OP.ACCEPT */
            if (key.isValid() && key.isAcceptable())
            {
                ServerSocketChannel serverSocketChannel = (ServerSocketChannel) keyChannel;

                if (serverSocketChannel.socket().getLocalPort() == NIODevice.myPort)
                {
                    NIOSelectorThread.processingAcceptEvent(serverSocketChannel, NIODevice.writableChannels, true);
                }
                else
                {
                    NIOSelectorThread.processingAcceptEvent(serverSocketChannel, NIODevice.readableChannels, false);
                }
            }
            /* OP.READ */
            else if (key.isValid() && key.isReadable())
            {
                SocketChannel socketChannel = (SocketChannel) keyChannel;

                if (key.attachment() == null)
                {
                    /* Read the message type and the message header with one read */
                    int messageType = NIODeviceUtil.UNDEFINED_MESSAGE;

                    try
                    {
                        messageType = NIODeviceUtil.readMessageStart(socketChannel, byteBuffer);
                    }
                    catch(XxDevException e)
                    {
                        messageType = NIODeviceUtil.END_OF_STREAM;
                    }

                    NIOSelectorThread.processingReadEvent(messageType, byteBuffer, (SocketChannel) keyChannel, key);
                }
                else
                {
                    /* The key has attached one object */
                    throw new XxDevException("Rank "+NIODevice.myRank+"->SelectorThread: key has attached one object! (this should never happen))");
                }
            }
            /* OP.WRITE */
            else if (key.isValid() && key.isWritable())
            {
                key.interestOps(SelectionKey.OP_READ);
            }
        }
    }

    private static void processingReadEvent(int messageType, ByteBuffer buffer, SocketChannel socketChannel, SelectionKey key) throws XxDevException
    {
        switch (messageType)
        {
            case NIODeviceUtil.EAGER_MESSAGE:
            {
                NIODeviceUtil.recvEagerMessage(socketChannel);
            }
            break;
            case NIODeviceUtil.RNDZV_START:
            {
                NIORecvRequest recvRequest = NIODeviceUtil.checkRendezvousACK(socketChannel);

                if(recvRequest != null)
                    NIODeviceUtil.sendRendezvousACK(recvRequest);
            }
            break;
            case NIODeviceUtil.RNDZV_ACK:
            {
                NIODeviceUtil.sendRendezvousMessage(socketChannel, key);
            }
            break;
            case NIODeviceUtil.RNDZV_DATA:
            {
                NIODeviceUtil.recvRendezvousMessage(socketChannel, key);
            }
            break;
            case NIODeviceUtil.END_OF_STREAM:
            {
                LOG.log(Level.DEBUG, () -> "A peer closed its connection or it failed: rank=" + NIODevice.myRank + ", channel=" + socketChannel);
            }
            break;
            case NIODeviceUtil.UNDEFINED_MESSAGE:
            {
                throw new XxDevException("Rank "+NIODevice.myRank+"->processingReadEvent: Impossible situation with UNDEFINED_MESSAGE messageType");
            }
            default:
            {
                throw new XxDevException("Rank "+NIODevice.myRank+"->processingReadEvent: Impossible situation with messageType <"+messageType+">");
            }
        }
    }

    /* CONNECTION MANAGEMENT */
    private static void processingAcceptEvent(ServerSocketChannel serverSocketChannel, SocketChannel[] socketsChannels, boolean blocking) throws XxDevException
    {
        SocketChannel peerChannel = null;
        boolean notify = false;
        ByteBuffer buffer = ByteBuffer.allocate(Integer.SIZE/8);
        buffer.clear();

        try
        {
            if(serverSocketChannel.isOpen())
                peerChannel = serverSocketChannel.accept();
            else
                throw new XxDevException("Rank "+NIODevice.myRank+"->ServerSocketChannel is closed, it's no possible to accept new connections");

            /* Without the lock of the channels: a peer that says nothing must not stop the thread that waits for all of them from giving up */
            peerChannel.configureBlocking(true);
            int bytes = peerChannel.read(buffer);

            if (bytes != Integer.SIZE/8)
                throw new XxDevException("Rank "+NIODevice.myRank+"->There was a problem receiving peer rank in processingAcceptEvent ("+bytes+" bytes received!) from "+peerChannel.socket().getRemoteSocketAddress());

            synchronized (socketsChannels)
            {
                buffer.flip();
                int peerRank = buffer.getInt();
                socketsChannels[peerRank] = peerChannel;

                final SocketAddress remoteAddress = peerChannel.socket().getRemoteSocketAddress();
                LOG.log(Level.DEBUG, () -> "Accepted a peer connection: rank=" + NIODevice.myRank + ", peer=" + peerRank + ", remoteAddress=" + remoteAddress
                        + ", direction=" + (blocking ? "writable" : "readable"));

                /*
                 * writableChannel is blocking
                 * readableChannel is not blocking
                 */
                if (blocking == true)
                {
                    int writableChannelsConnected = NIOSelectorThread.getConnectedSocketChannels(socketsChannels);

                    if (writableChannelsConnected == NIODevice.nprocs)
                        notify = true;

                    LOG.log(Level.DEBUG, () -> "Peer channels connected: rank=" + NIODevice.myRank + ", direction=writable, connected=" + writableChannelsConnected + ", expected=" + NIODevice.nprocs);

                    peerChannel.configureBlocking(blocking);
                }
                else
                {
                    int readableChannelsConnected = NIOSelectorThread.getConnectedSocketChannels(socketsChannels);

                    if(readableChannelsConnected == NIODevice.nprocs)
                        notify = true;

                    LOG.log(Level.DEBUG, () -> "Peer channels connected: rank=" + NIODevice.myRank + ", direction=readable, connected=" + readableChannelsConnected + ", expected=" + NIODevice.nprocs);

                    peerChannel.configureBlocking(blocking);
                    peerChannel.register(NIODevice.selector, SelectionKey.OP_READ | SelectionKey.OP_WRITE);
                }

                peerChannel.socket().setTcpNoDelay(true);
                NIODeviceUtil.configureSocketBuffers(peerChannel.socket());

                if (notify)
                {
                    socketsChannels.notify();
                }
            }
        }
        catch(IOException ioe)
        {
            throw new XxDevException(ioe);
        }
    }

    static int getConnectedSocketChannels(SocketChannel[] socketChannels)
    {
        int cont = 0;

        for(int i=0;i<NIODevice.nprocs;i++)
        {
            if(i == NIODevice.myRank)
            {
                cont++;
                continue;
            }

            if(socketChannels[i] != null && socketChannels[i].isConnected())
                cont++;
        }
        return cont;
    }
}
