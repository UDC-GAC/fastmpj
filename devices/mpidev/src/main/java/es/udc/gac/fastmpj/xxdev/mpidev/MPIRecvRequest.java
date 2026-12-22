package es.udc.gac.fastmpj.xxdev.mpidev;

import java.nio.IntBuffer;
import java.util.concurrent.locks.ReentrantLock;

import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;

class MPIRecvRequest extends MPIRequest
{
    //For serialized objects
    private IntBuffer IntBuf = null;
    private Object obj = null;
    private byte[] objBytes = null;
    private int offset;
    private int count;
    private int context;
    private MPIRecvRequest auxRequest = null;
    /** Only for a receive of objects, whose state can be changed by the process that waits for it and by a send of objects to this same process */
    private ReentrantLock lock = null;

    public MPIRecvRequest()
    {
        super();
    }

    @Override
    public Status iwait()
    {
        if(this.obj != null)
            return iwaitObjects();

        if(this.waitcalled == 0)
        {
            // The native wait consumes the request even if it ends with an error (a truncated message), so it cannot be waited for again
            this.waitcalled = 1;
            nativeIwait(this.status, this.handle, this.datatype, this.datatypeSize);
            this.status.getSource().setRank(this.status.getRank());
        }
        return this.status;
    }

    @Override
    public Status itest()
    {
        if(this.waitcalled == 1)
            return this.status;

        if(this.obj != null)
            return itestObjects();

        int isCompleted = test();

        if(isCompleted==1)
        {
            this.waitcalled = 1;
            this.status.getSource().setRank(this.status.getRank());
            return this.status;
        }
        return null;
    }

    private Status iwaitObjects()
    {
        this.lock.lock();

        try
        {
            if(this.waitcalled == 0)
            {
                // The native wait consumes the request even if it ends with an error (a truncated message), so it cannot be waited for again
                this.waitcalled = 1;

                try
                {
                    postData();
                    nativeIwait(this.status, this.handle, this.datatype, this.datatypeSize);
                    this.status.getSource().setRank(this.status.getRank());
                    deserialize();
                }
                finally
                {
                    MPIDevice.forgetObjectReceive(this);
                }
            }

            return this.status;
        }
        finally
        {
            this.lock.unlock();
        }
    }

    private Status itestObjects()
    {
        this.lock.lock();

        try
        {
            if(this.waitcalled == 1)
                return this.status;

            if(this.auxRequest.itest() == null)
                return null;

            postData();

            if(test() == 1)
            {
                this.waitcalled = 1;

                try
                {
                    this.status.getSource().setRank(this.status.getRank());
                    deserialize();
                }
                finally
                {
                    MPIDevice.forgetObjectReceive(this);
                }

                return this.status;
            }

            return null;
        }
        finally
        {
            this.lock.unlock();
        }
    }

    /**
     * Posts the receive of the data of the message, once its size has arrived: a message of objects is two messages, the size and the data, and the
     * data are received into an array of exactly that size. It does nothing if it was posted already, by a test, by a wait or by a send to this same
     * process. The caller holds the lock.
     */
    private void postData()
    {
        if(this.objBytes != null)
            return;

        Status aux = this.auxRequest.iwait();
        int size = this.IntBuf.get();

        this.objBytes = new byte[size];
        nativeRequestIrecvByte(this.objBytes, aux.getRank(), aux.getTag(), this.context, 0, size, this);
    }

    /**
     * Called by a send of objects to this same process, for every receive of objects that has not completed. A synchronous send to the same process
     * completes only when a receive for its data is posted, and this one posts it when the process waits or tests, which it does after the send: the
     * process would wait for ever, though the receive was posted before. A receive whose size has not arrived, or that another thread is waiting for,
     * is left alone: the thread that waits posts the data itself.
     */
    void postDataIfSizeArrived()
    {
        if(this.lock == null || !this.lock.tryLock())
            return;

        try
        {
            if(this.waitcalled == 0 && this.objBytes == null && this.auxRequest.itest() != null)
                postData();
        }
        finally
        {
            this.lock.unlock();
        }
    }

    private int test()
    {
        try
        {
            return nativeItest(this.status, this.handle, this.datatype, this.datatypeSize);
        }
        catch(XxDevException e)
        {
            // The test has consumed the request even though it raises the error (a truncated message), so it cannot be waited for again
            this.waitcalled = 1;
            throw e;
        }
    }

    /** Reads the objects of the message; a message with more than the receive has room for is an error, as in the other devices. */
    private void deserialize()
    {
        int room = this.count;
        boolean[] tooLong = new boolean[1];

        this.count = DeviceUtil.Deserialize(this.objBytes, this.obj, offset, room, tooLong);

        if(tooLong[0])
        {
            // The message has been taken out of MPI: waiting again for it would never end
            this.waitcalled = 1;
            throw MPIDevice.truncated(this.status.getRank(), this.status.getTag(), room);
        }

        status.setNumObj(this.count);
    }

    @Override
    public void free()
    {
        if(this.lock != null)
            MPIDevice.forgetObjectReceive(this);

        this.auxRequest = null;
        this.obj = null;
        this.IntBuf = null;
    }

    void setObj(Object obj)
    {
        this.obj = obj;
        this.lock = new ReentrantLock();
    }

    void setObjBytes(byte[] bytes)
    {
        this.objBytes = bytes;
    }

    byte[] getObjBytes()
    {
        return this.objBytes;
    }

    void setCount(int count)
    {
        this.count = count;
    }

    void setOffset(int offset)
    {
        this.offset = offset;
    }

    void setSize(IntBuffer size)
    {
        this.IntBuf = size;
    }

    void setAuxRequest(MPIRecvRequest auxRequest)
    {
        this.auxRequest = auxRequest;
    }

    void setContext(int context)
    {
        this.context = context;
    }

    private native void nativeRequestIrecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, MPIRecvRequest req);
    private native void nativeRequestRecvByte(byte buf[], int rankSrc, int tag, int context, int offset, int count, Status status);
    private native void nativeIwait(Status status, long handle, long datatype, int datatypeSize);
    private native int nativeItest(Status status, long handle, long datatype, int datatypeSize);
}
