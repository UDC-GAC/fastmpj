package es.udc.gac.fastmpj.xxdev.niodev;

import java.lang.System.Logger.Level;

import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;

abstract class NIORequest extends Request
{
    private static final System.Logger LOG = System.getLogger(NIORequest.class.getName());
    private static final boolean TRACE = LOG.isLoggable(Level.TRACE);

    private int rankSrc;
    private int rankDst;
    private int tag;
    private int context;
    private Object buffer;
    private int offset;
    private int count;
    private int datatype;
    private int dataSize;
    private volatile boolean completed;
    /* A driver that leaves asks this waiting thread to take the progress over (see NIOProgress) */
    private boolean takeOver;
    private byte[] serializedBuffer;
    /* Why the operation completed in failure (a message that did not fit in the receive): iwait and itest throw it */
    private XxDevException error;

    NIORequest()
    {}

    NIORequest(int rankSrc, int tag, int context)
    {
        this.setRankSrc(rankSrc);
        this.setTag(tag);
        this.setContext(context);
    }

    NIORequest(int rankSrc, int rankDst, int tag, int context, int dataSize)
    {
        this.rankSrc = rankSrc;
        this.rankDst = rankDst;
        this.tag = tag;
        this.context = context;
        this.dataSize = dataSize;
        this.completed = false;
    }

    NIORequest(int rankSrc, int rankDst, int tag, int context, Object buffer, int offset, int count, int datatype, int dataSize)
    {
        this.rankSrc = rankSrc;
        this.rankDst = rankDst;
        this.tag = tag;
        this.context = context;
        this.buffer = buffer;
        this.offset = offset;
        this.count = count;
        this.datatype = datatype;
        this.dataSize = dataSize;
        this.completed = false;
    }

    @Override
    public boolean cancel()
    {
        return false;
    }

    @Override
    public Status iwait()
    {
        if(NIOProgress.ENABLED)
        {
            this.waitDriving();

            if(this.error != null)
                throw this.error;

            return this.status;
        }

        /* Polling: if the operation finishes within SPIN_NANOS the thread never sleeps (see niodev.properties) */
        final long spinNanos = NIODeviceUtil.SPIN_NANOS;

        if(spinNanos > 0 && !this.completed)
        {
            final long deadline = System.nanoTime() + spinNanos;

            while(!this.completed && System.nanoTime() - deadline < 0)
                Thread.onSpinWait();
        }

        synchronized (this)
        {
            if(!this.completed)
            {
                if(TRACE)
                    LOG.log(Level.TRACE, "Waiting for a request to complete: rank=" + NIODevice.myRank + ", type=" + (this instanceof NIORecvRequest ? "receive" : "send")
                            + ", tag=" + tag + ", context=" + context);
                this.waitMe();
            }
        }

        if(this.error != null)
            throw this.error;

        return this.status;
    }

    /**
     * Waits for the request by driving the progress (see NIOProgress). A thread that finds another one driving waits on the monitor until the request
     * completes or the driver hands the role over; the timeout covers a hand over that nobody saw.
     */
    private void waitDriving()
    {
        while(!this.completed)
        {
            if(NIOProgress.drive(this))
                continue;

            synchronized (this)
            {
                if(this.completed)
                    break;

                NIOProgress.addMonitorWaiter(this);

                try
                {
                    if(!this.takeOver)
                        this.wait(1);

                    this.takeOver = false;
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    throw new XxDevException(e);
                }
                finally
                {
                    NIOProgress.removeMonitorWaiter(this);
                }
            }
        }
    }

    /** The driver leaves: this waiting thread tries to drive. */
    synchronized void takeOver()
    {
        this.takeOver = true;
        this.notify();
    }

    @Override
    public Status itest()
    {
        if(!this.completed)
            NIOProgress.poll();

        synchronized (this)
        {
            if (this.completed)
            {
                if(this.error != null)
                    throw this.error;

                return this.status;
            }
            else
                return null;
        }
    }

    void setError(XxDevException error)
    {
        this.error = error;
    }

    @Override
    public void free()
    {}

    /**
     * Method used to notify that the communication operation has finished.
     */
    synchronized void notifyMe()
    {
        this.completed = true;
        NIOProgress.completedElsewhere();

        try
        {
            this.notify();
        }
        catch (Exception e)
        {
            throw new XxDevException(e);
        }
    }

    /**
     * Method used by iwait() to actually wait for the communication to finish.
     */
    synchronized void waitMe()
    {
        while (!this.completed)
        {
            try
            {
                this.wait();
            }
            catch (Exception e)
            {
                throw new XxDevException(e);
            }
        }
    }

    @Override
    public String toString()
    {
        return "rankSrc<"+this.rankSrc+"> rankDst<"+this.rankDst+"> tag<"+this.getTag()+">"+" context<"+this.getContext()+">";
    }

    int getRankSrc()
    {
        return rankSrc;
    }

    void setRankSrc(int rankSrc)
    {
        this.rankSrc = rankSrc;
    }

    int getRankDst()
    {
        return rankDst;
    }

    void setRankDst(int rankDst)
    {
        this.rankDst = rankDst;
    }

    int getTag()
    {
        return tag;
    }

    void setTag(int tag)
    {
        this.tag = tag;
    }

    int getContext()
    {
        return context;
    }

    void setContext(int context)
    {
        this.context = context;
    }

    boolean isCompleted()
    {
        return completed;
    }

    void setCompleted(boolean completed)
    {
        this.completed = completed;
    }

    Object getBuffer()
    {
        return buffer;
    }

    void setBuffer(Object buffer)
    {
        this.buffer = buffer;
    }

    int getOffset()
    {
        return offset;
    }

    void setOffset(int offset)
    {
        this.offset = offset;
    }

    int getCount()
    {
        return count;
    }

    void setCount(int count)
    {
        this.count = count;
    }

    int getDatatype()
    {
        return datatype;
    }

    void setDatatype(int datatype)
    {
        this.datatype = datatype;
    }

    int getDataSize()
    {
        return dataSize;
    }

    void setDataSize(int dataSize)
    {
        this.dataSize = dataSize;
    }

    byte[] getSerializedBuffer()
    {
        return serializedBuffer;
    }

    void setSerializedBuffer(byte[] serializedBuffer)
    {
        this.serializedBuffer = serializedBuffer;
    }
}
