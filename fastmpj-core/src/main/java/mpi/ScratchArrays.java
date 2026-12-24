package mpi;

import java.lang.ref.SoftReference;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

/**
 * The temporary arrays of the collective operations. An algorithm takes one, and gives it back when no message uses it any more, so that the next
 * call finds it: a new array for each message has to be cleared and collected, and a device that registers the memory of its messages with the
 * network (ibvdev) has to register each one.
 * <p>
 * What is in an array that is taken is what its last user left. An array that is not given back, because the operation failed, is just garbage.
 * <p>
 * The lengths are rounded up (powers of two up to 1 MiB, and multiples of 1 MiB above), so that messages of similar sizes share the arrays. Those
 * that wait to be used again take up to a limit, the ones that were used last, and the virtual machine can have them back if it needs the memory.
 * Arrays of objects are never kept, because they would hold the objects of the program, nor are small ones, which cost less to make than to look for.
 */
final class ScratchArrays
{
    private static final int SMALLEST = 4096;
    private static final int MEBIBYTE = 1 << 20;

    private static final class Idle
    {
        final SoftReference<Object> array;
        final Class<?> type;
        final int length;
        final long bytes;

        Idle(Object array, Class<?> type, int length, long bytes)
        {
            this.array = new SoftReference<>(array);
            this.type = type;
            this.length = length;
            this.bytes = bytes;
        }
    }

    private final long limit;
    /* From the one that was given back first to the last one */
    private final List<Idle> idle = new ArrayList<>();
    private long idleBytes = 0;

    ScratchArrays(long limit)
    {
        this.limit = limit;
    }

    /** An array with room for {@code count} items of the type, and maybe for more, that nobody else has. */
    Object take(Datatype datatype, int count) throws MPIException
    {
        Class<?> type = datatype.getDatatypeClass();

        if(!type.isPrimitive())
            return datatype.createArray(count);

        long bytes = (long) count * datatype.Size() * width(type);

        if(bytes < SMALLEST || roundUp(bytes) / width(type) > Integer.MAX_VALUE - 8)
            return datatype.createArray(count);

        int length = (int) (roundUp(bytes) / width(type));

        synchronized(this)
        {
            for(int i = idle.size() - 1; i >= 0; i--)
            {
                Idle candidate = idle.get(i);

                if(candidate.type == type && candidate.length == length)
                {
                    Object array = remove(i).array.get();

                    if(array != null)
                        return array;
                }
            }
        }

        return Array.newInstance(type, length);
    }

    /** Gives back an array that was taken: no message may be using it, and the caller must not use it again. */
    void give(Object array)
    {
        Class<?> type = array.getClass().getComponentType();

        if(!type.isPrimitive())
            return;

        int length = Array.getLength(array);
        long bytes = (long) length * width(type);

        if(bytes < SMALLEST || bytes > limit || bytes != roundUp(bytes))
            return;

        synchronized(this)
        {
            while(idleBytes + bytes > limit)
                remove(0);

            idle.add(new Idle(array, type, length, bytes));
            idleBytes += bytes;
        }
    }

    synchronized long idleBytes()
    {
        return idleBytes;
    }

    private Idle remove(int i)
    {
        Idle removed = idle.remove(i);

        idleBytes -= removed.bytes;
        return removed;
    }

    private static long roundUp(long bytes)
    {
        if(bytes > MEBIBYTE)
            return (bytes + MEBIBYTE - 1) / MEBIBYTE * MEBIBYTE;

        long rounded = SMALLEST;

        while(rounded < bytes)
            rounded *= 2;

        return rounded;
    }

    private static int width(Class<?> type)
    {
        if(type == Long.TYPE || type == Double.TYPE)
            return 8;

        if(type == Integer.TYPE || type == Float.TYPE)
            return 4;

        return type == Short.TYPE || type == Character.TYPE ? 2 : 1;
    }
}
