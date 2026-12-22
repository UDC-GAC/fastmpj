package mpi;

import java.lang.reflect.Array;

/**
 * A derived type whose elements are not the ones that follow each other from the offset of the buffer (mpiJava 1.2, 3.12): it is the sequence of the displacements
 * of its elements, in units of the index of the array and in the order of the message, and the items of a message are one extent apart. The elements that a send takes
 * are copied to an array that the device sends, and the ones that a receive gets are copied from the array that the device filled, so the devices only see arrays of
 * the basic type.
 */
final class MappedDatatype extends DerivedDatatype
{
    private final int[] disps;
    /* The same sequence as runs of consecutive displacements, which are moved with one System.arraycopy each */
    private final int[] runStart;
    private final int[] runLength;
    private final int minDisp;
    private final int maxDisp;
    private final Bounds bounds;

    private MappedDatatype(Datatype element, int[] disps, Bounds bounds)
    {
        super(element);
        this.disps = disps;
        this.bounds = bounds;

        int runs = 0, min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;

        for(int i = 0; i < disps.length; i++)
        {
            if(i == 0 || disps[i] != disps[i - 1] + 1)
                runs++;

            min = Math.min(min, disps[i]);
            max = Math.max(max, disps[i]);
        }

        this.runStart = new int[runs];
        this.runLength = new int[runs];

        for(int i = 0, run = -1; i < disps.length; i++)
        {
            if(i == 0 || disps[i] != disps[i - 1] + 1)
            {
                run++;
                this.runStart[run] = disps[i];
            }

            this.runLength[run]++;
        }

        this.minDisp = min;
        this.maxDisp = max;
        this.setSize(disps.length);
        this.setSizeInBytes(element.getSizeInBytes() * disps.length);
        this.setLb((int) bounds.lower());
        this.setUb((int) bounds.upper());
        this.setExtent(this.getUb() - this.getLb());
    }

    @Override
    Bounds bounds()
    {
        return bounds;
    }

    /**
     * The type that has a copy of {@code old} at each of the positions, in that order, which are in units of the index of the array. When the result is a block of elements it is
     * a contiguous type, which is sent and received in place.
     */
    static Datatype place(Datatype old, long[] positions) throws MPIException
    {
        checkOld(old);

        int[] oldDisps = displacements(old);
        long total = (long) positions.length * oldDisps.length;

        if(total > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("The derived datatype has too many elements: " + total + ".");

        int[] disps = new int[(int) total];
        int next = 0;

        for(long position : positions)
            for(int d : oldDisps)
                disps[next++] = fit(position + d);

        return assemble(old.getElementType(), disps, positions.length == 0 ? Bounds.NOTHING : old.bounds().spread(least(positions), greatest(positions)));
    }

    /**
     * The type that has {@code blocklengths[i]} copies of {@code types[i]}, one extent apart, from the position {@code displacements[i]}, for each i in that order. The types with a
     * definite base type must have the same one, which is the one of the result (mpiJava 1.2 3.12): the markers have none.
     */
    static Datatype struct(int[] blocklengths, int[] displacements, Datatype[] types) throws MPIException
    {
        Datatype element = null;
        long total = 0;

        for(int i = 0; i < types.length; i++)
        {
            checkOld(types[i]);

            Datatype each = types[i].getElementType();

            if(each != MPI.LB && each != MPI.UB)
            {
                if(element != null && element.getDatatypeClass() != each.getDatatypeClass())
                    throw new MPIErrType("Error in Datatype.Struct() method: the types of the blocks do not have the same base type: " + element.Get_name() + " and " + each.Get_name() + ".");

                if(element == null)
                    element = each;
            }

            total += (long) blocklengths[i] * types[i].Size();
        }

        if(total > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("The derived datatype has too many elements: " + total + ".");

        int[] disps = new int[(int) total];
        int next = 0;
        Bounds bounds = Bounds.NOTHING;

        for(int i = 0; i < types.length; i++)
        {
            if(blocklengths[i] == 0)
                continue;

            int[] oldDisps = displacements(types[i]);
            long[] positions = new long[blocklengths[i]];

            for(int j = 0; j < positions.length; j++)
                positions[j] = (long) displacements[i] + (long) j * types[i].Extent();

            for(long position : positions)
                for(int d : oldDisps)
                    disps[next++] = fit(position + d);

            bounds = bounds.union(types[i].bounds().spread(least(positions), greatest(positions)));
        }

        if(element == null)
            element = types.length > 0 ? types[0].getElementType() : MPI.BYTE;

        return assemble(element, disps, bounds);
    }

    /** A block of elements with no marker is a contiguous type, which is sent and received in place; any other is a mapped type. */
    private static Datatype assemble(Datatype element, int[] disps, Bounds bounds) throws MPIException
    {
        fit(bounds.lower());
        fit(bounds.upper());

        boolean block = !bounds.hasMarkers();

        for(int i = 0; i < disps.length && block; i++)
            block = disps[i] == i;

        return block ? new Contiguous(disps.length, element) : new MappedDatatype(element, disps, bounds);
    }

    private static int fit(long value) throws MPIException
    {
        if(value < Integer.MIN_VALUE || value > Integer.MAX_VALUE)
            throw new MPIErrArg("A displacement or a bound of the derived datatype is out of the range of an int: " + value + ".");

        return (int) value;
    }

    private static long least(long[] values)
    {
        long least = Long.MAX_VALUE;

        for(long value : values)
            least = Math.min(least, value);

        return least;
    }

    private static long greatest(long[] values)
    {
        long greatest = Long.MIN_VALUE;

        for(long value : values)
            greatest = Math.max(greatest, value);

        return greatest;
    }

    /** The types that the constructors take as the old type. */
    static void checkOld(Datatype old) throws MPIException
    {
        if(old == null)
            throw new MPIErrType("The old datatype is null.");
    }

    private static int[] displacements(Datatype type) throws MPIException
    {
        if(type instanceof MappedDatatype)
            return ((MappedDatatype) type).disps;

        int[] disps = new int[type.Size()];

        for(int i = 0; i < disps.length; i++)
            disps[i] = i;

        return disps;
    }

    int minDisplacement()
    {
        return minDisp;
    }

    int maxDisplacement()
    {
        return maxDisp;
    }

    @Override
    boolean isDense()
    {
        return false;
    }

    @Override
    void gather(Object buf, int offset, int count, Object into, int intoOffset) throws MPIException
    {
        int to = intoOffset;

        for(int i = 0; i < count; i++)
        {
            int item = offset + i * this.Extent();

            for(int r = 0; r < runStart.length; r++)
            {
                System.arraycopy(buf, item + runStart[r], into, to, runLength[r]);
                to += runLength[r];
            }
        }
    }

    @Override
    void scatter(Object elements, int from, int received, Object buf, int offset, int count) throws MPIException
    {
        int left = received;

        for(int i = 0; left > 0; i++)
        {
            int item = offset + i * this.Extent();

            for(int r = 0; r < runStart.length && left > 0; r++)
            {
                int n = Math.min(runLength[r], left);

                System.arraycopy(elements, from, buf, item + runStart[r], n);
                from += n;
                left -= n;
            }
        }
    }

    @Override
    void checkBounds(Object buf, int offset, int count) throws MPIException
    {
        if(count <= 0 || disps.length == 0)
            return;

        if(!buf.getClass().isArray())
            throw new MPIErrBuffer("The buffer argument is not an array.");

        long first = (long) offset + minDisp;
        long last = (long) offset + (long) (count - 1) * this.Extent() + maxDisp;

        if(first < 0 || last >= Array.getLength(buf))
            throw new MPIErrBuffer("The buffer is too small for " + count + " items of the datatype at the offset " + offset + ": it needs the positions " + first + " to " + last
                    + " and the array has " + Array.getLength(buf) + " elements.");
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return this.getBaseType().createArray(count * this.Size());
    }

    @Override
    Class<?> getDatatypeClass() throws MPIException
    {
        return this.getBaseType().getDatatypeClass();
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        this.checkBounds(inbuf, offset, count);

        Object elements = this.createArray(count);

        this.gather(inbuf, offset, count, elements, 0);

        return this.getBaseType().pack(elements, 0, count * this.Size(), outbuf, position);
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        this.checkBounds(outbuf, offset, count);

        Object elements = this.createArray(count);
        int unpacked = this.getBaseType().unpack(inbuf, position, elements, 0, count * this.Size());

        this.scatter(elements, count * this.Size(), outbuf, offset, count);

        return unpacked;
    }
}
