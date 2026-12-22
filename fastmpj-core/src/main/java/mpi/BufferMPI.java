package mpi;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * A buffer for buffered sends: an array of items of one datatype, to be attached with {@link MPI#Buffer_attach(BufferMPI)}.
 */
public class BufferMPI
{
    private Object buffer;
    private Class<?> bufferClass;
    private int bufferLength;
    private Datatype datatype;
    /* An array of bytes (mpiJava 1.2) only gives the space, counted in bytes: each message waits in an array of its own. Otherwise the space is counted in elements of the array, which is where the messages are copied to */
    private final boolean bytes;
    /* The parts of the array that buffered sends hold until the device has delivered them, in the order of the array (MPI-1.3 3.6) */
    private final List<Block> blocks = new ArrayList<>();

    /** A part of the array that a buffered send holds. A block without a request has been reserved and its send has not started. */
    static final class Block
    {
        final int start;
        final int length;
        private es.udc.gac.fastmpj.xxdev.Request request;

        private Block(int start, int length)
        {
            this.start = start;
            this.length = length;
        }
    }

    /**
     * Creates a buffer with room for {@code count} items of {@code datatype}.
     *
     * @param count number of items
     * @param datatype datatype of the items
     */
    public BufferMPI(int count, Datatype datatype)
    {
        this.buffer = datatype.createArray(count);
        this.datatype = datatype;
        this.bufferLength = count;
        this.bufferClass = datatype.getDatatypeClass();
        this.bytes = false;
    }

    BufferMPI(byte[] storage)
    {
        this.buffer = storage;
        this.datatype = MPI.BYTE;
        this.bufferLength = storage.length;
        this.bufferClass = byte.class;
        this.bytes = true;
    }

    /**
     * The bytes that a message needs in an array of bytes: the elements of its base type, which are the {@code elements} first ones of {@code storage}, or what the serialization of
     * the objects takes. It is the size that {@code Pack_size} gives.
     */
    static long messageSize(Object storage, int elements, Datatype datatype) throws MPIException
    {
        if(datatype.getElementType() == MPI.OBJECT)
            return ObjectBasicDatatype.packObject((Object[]) storage, 0, elements).length;

        return (long) datatype.getElementType().getSizeInBytes() * elements;
    }

    void free()
    {
        this.buffer = null;
        this.bufferClass = null;
        this.datatype = null;

        synchronized(this.blocks)
        {
            this.blocks.clear();
        }
    }

    /**
     * Reserves {@code elements} consecutive elements of the array, in the first gap between the parts that sends hold that is big enough, and returns the part, or
     * {@code null} if there is no room. The parts of the sends that the device has delivered are free again.
     */
    Block reserve(long elements)
    {
        synchronized(this.blocks)
        {
            this.blocks.removeIf(BufferMPI::delivered);

            int free = 0;

            for(int i = 0; i <= this.blocks.size(); i++)
            {
                int end = i == this.blocks.size() ? Array.getLength(this.buffer) : this.blocks.get(i).start;

                if(end - free >= elements)
                {
                    Block block = new Block(free, (int) elements);

                    if(elements > 0)
                        this.blocks.add(i, block);

                    return block;
                }

                if(i < this.blocks.size())
                    free = end + this.blocks.get(i).length;
            }

            return null;
        }
    }

    /** The send that holds the block has started: the block is free again when the device has delivered it. */
    void attach(Block block, es.udc.gac.fastmpj.xxdev.Request request)
    {
        synchronized(this.blocks)
        {
            block.request = request;
        }
    }

    /** The send that was going to hold the block did not start. */
    void release(Block block)
    {
        synchronized(this.blocks)
        {
            this.blocks.remove(block);
        }
    }

    /** Waits until every send that holds a part of the array has been delivered; if some failed, the first error is thrown after waiting for all. */
    void drain() throws MPIException
    {
        List<Block> pending;

        synchronized(this.blocks)
        {
            pending = new ArrayList<>(this.blocks);
        }

        XxDevException failure = null;

        for(Block block : pending)
        {
            if(block.request == null)
                continue;

            try
            {
                block.request.iwait();
            }
            catch(XxDevException e)
            {
                if(failure == null)
                    failure = e;
            }
        }

        synchronized(this.blocks)
        {
            this.blocks.clear();
        }

        if(failure != null)
            throw MPIException.of(failure);
    }

    /* A send that completed in failure is finished too: it does not read the array anymore */
    private static boolean delivered(Block block)
    {
        if(block.request == null)
            return false;

        try
        {
            return block.request.itest() != null;
        }
        catch(XxDevException e)
        {
            return true;
        }
    }

    boolean isBytes()
    {
        return this.bytes;
    }

    Object getArray()
    {
        return this.buffer;
    }

    int getBufferLentgh()
    {
        return this.bufferLength;
    }

    Class<?> getBufferClass()
    {
        return this.bufferClass;
    }

    Datatype getDatatype()
    {
        return this.datatype;
    }
}
