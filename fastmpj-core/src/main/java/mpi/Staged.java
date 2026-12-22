package mpi;

import java.lang.reflect.Array;

/**
 * A buffer of a collective operation seen as the array of basic elements that the algorithms work on, which only know basic types. A buffer of a type that is a block of elements is used
 * in place, with its counts and displacements converted from items to elements (the displacements of the {@code v} operations are in extents of the type). A buffer of another derived type is
 * copied to a temporary array that holds the elements of its items one after another (a send), or is received in a temporary array whose elements are put where the items go when the
 * operation has finished ({@link #land}).
 */
final class Staged
{
    final Object array;
    final int offset;
    /* The elements of each block and where each one starts in the array, for the buffers of the operations that have a count and a displacement for each process */
    final int[] counts;
    final int[] displs;
    final Datatype element;

    private final Comm comm;
    private final Datatype type;
    /* What a receive puts the elements in when it has finished: null for a buffer that is used in place or that is sent */
    private final Object landing;
    private final int[] positions;
    private final int[] items;
    private final int[] starts;

    private Staged(Object array, int offset, int[] counts, int[] displs, Datatype type)
    {
        this(null, array, offset, counts, displs, type, null, null, null, null);
    }

    private Staged(Comm comm, Object array, int offset, int[] counts, int[] displs, Datatype type, Object landing, int[] positions, int[] items, int[] starts)
    {
        this.array = array;
        this.offset = offset;
        this.counts = counts;
        this.displs = displs;
        this.element = type.getElementType();
        this.comm = comm;
        this.type = type;
        this.landing = landing;
        this.positions = positions;
        this.items = items;
        this.starts = starts;
    }

    /** The elements of {@code items} items at {@code offset}, to send. */
    static Staged read(Comm comm, Object buf, int offset, int items, Datatype type) throws MPIException
    {
        return one(comm, buf, offset, items, type, true);
    }

    /** Room for the elements of {@code items} items to receive at {@code offset}. */
    static Staged write(Comm comm, Object buf, int offset, int items, Datatype type) throws MPIException
    {
        return one(comm, buf, offset, items, type, false);
    }

    /** The blocks of {@code counts[i]} items at the displacement {@code displs[i]}, in extents of the type, to send. */
    static Staged readBlocks(Comm comm, Object buf, int offset, int[] counts, int[] displs, Datatype type) throws MPIException
    {
        return blocks(comm, buf, offset, counts, displs, type, true);
    }

    /** Room for the blocks of {@code counts[i]} items at the displacement {@code displs[i]}, in extents of the type, to receive. */
    static Staged writeBlocks(Comm comm, Object buf, int offset, int[] counts, int[] displs, Datatype type) throws MPIException
    {
        return blocks(comm, buf, offset, counts, displs, type, false);
    }

    /** The counts and displacements of a process that has no data in the operation (the buffer of the root only is significant) but whose algorithm reads them: nothing is copied. */
    static Staged unused(Object buf, int offset, int[] counts, int[] displs, Datatype type)
    {
        return new Staged(buf, offset, scale(counts, type.Size()), scale(displs, type.Extent()), type);
    }

    static int[] scale(int[] values, int factor)
    {
        if(values == null)
            return null;

        int[] scaled = new int[values.length];

        for(int i = 0; i < values.length; i++)
            scaled[i] = values[i] * factor;

        return scaled;
    }

    /* An array of the type of buf, which a process that does not use its buffer may not have */
    private static Object elements(Object buf, Datatype type, long count) throws MPIException
    {
        if(count > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("The operation has too many elements: " + count + ".");

        return buf == null ? type.getElementType().createArray((int) count) : Array.newInstance(buf.getClass().getComponentType(), (int) count);
    }

    private static Staged one(Comm comm, Object buf, int offset, int count, Datatype type, boolean read) throws MPIException
    {
        if(type.isDense())
            return new Staged(buf, offset, null, null, type);

        try
        {
            type.checkBounds(buf, offset, count);

            Object array = elements(buf, type, (long) count * type.Size());

            if(read)
                type.gather(buf, offset, count, array, 0);

            return new Staged(comm, array, 0, null, null, type, read ? null : buf, new int[] {offset}, new int[] {count}, new int[] {0});
        }
        catch(MPIException e)
        {
            throw comm.error(e);
        }
    }

    private static Staged blocks(Comm comm, Object buf, int offset, int[] counts, int[] displs, Datatype type, boolean read) throws MPIException
    {
        if(type.isDense())
            return new Staged(buf, offset, scale(counts, type.Size()), scale(displs, type.Extent()), type);

        try
        {
            int n = counts.length;
            int[] positions = new int[n], starts = new int[n];
            long total = 0;

            for(int i = 0; i < n; i++)
            {
                long at = (long) offset + (long) displs[i] * type.Extent();

                if(at < Integer.MIN_VALUE || at > Integer.MAX_VALUE)
                    throw new MPIErrArg("A displacement of the operation is out of the range of an int: " + at + ".");

                positions[i] = (int) at;
                starts[i] = (int) total;
                total += (long) counts[i] * type.Size();
            }

            Object array = elements(buf, type, total);

            for(int i = 0; i < n; i++)
            {
                type.checkBounds(buf, positions[i], counts[i]);

                if(read)
                    type.gather(buf, positions[i], counts[i], array, starts[i]);
            }

            return new Staged(comm, array, 0, scale(counts, type.Size()), starts, type, read ? null : buf, positions, counts, starts);
        }
        catch(MPIException e)
        {
            throw comm.error(e);
        }
    }

    /** Puts the elements that were received where the items go. There is nothing to do for a buffer that is used in place or that was sent. */
    void land() throws MPIException
    {
        if(landing == null)
            return;

        try
        {
            for(int i = 0; i < items.length; i++)
                type.scatter(array, starts[i], items[i] * type.Size(), landing, positions[i], items[i]);
        }
        catch(MPIException e)
        {
            throw comm.error(e);
        }
    }
}
