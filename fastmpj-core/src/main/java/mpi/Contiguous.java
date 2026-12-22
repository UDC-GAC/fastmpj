package mpi;

class Contiguous extends DerivedDatatype
{
    private int numberOfContiguousElements;
    private int baseTypeSize;

    Contiguous(int count, Datatype baseType, String name)
    {
        super(baseType);
        this.numberOfContiguousElements = count;
        this.baseTypeSize = baseType.Size();
        this.setSize(baseTypeSize * numberOfContiguousElements);
        this.setSizeInBytes(baseType.getSizeInBytes() * numberOfContiguousElements);
        this.Set_name(name);
        computeBounds();
    }

    Contiguous(int count, Datatype baseType)
    {
        super(baseType);
        this.numberOfContiguousElements = count;
        this.baseTypeSize = baseType.Size();
        this.setSize(baseTypeSize * numberOfContiguousElements);
        this.setSizeInBytes(baseType.getSizeInBytes() * numberOfContiguousElements);
        computeBounds();
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return this.getBaseType().createArray(count*numberOfContiguousElements);
    }

    @Override
    Class<?> getDatatypeClass() throws MPIException
    {
        return this.getBaseType().getDatatypeClass();
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        return this.getBaseType().pack(inbuf, offset, count*numberOfContiguousElements, outbuf, position);
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        return this.getBaseType().unpack(inbuf, position, outbuf, offset, count*numberOfContiguousElements);
    }

    @Override
    Bounds bounds()
    {
        return Bounds.block(this.Size());
    }

    private void computeBounds()
    {
        this.setLb(Integer.MAX_VALUE);
        this.setUb(Integer.MIN_VALUE);
        this.setExtent(0);

        /* Follow MPICH in defining extent to be zero if bounds are undefined (i.e. empty type) */
        if (baseTypeSize != 0)
        {
            if (numberOfContiguousElements > 0)
            {
                // Assume all extents are non-negative.
                int oldExtent = this.getBaseType().Extent();
                this.setExtent(numberOfContiguousElements * oldExtent);
                this.setLb(this.getBaseType().Lb());
                this.setUb(this.getBaseType().Ub() + (numberOfContiguousElements - 1) * oldExtent);
            }
        }
    }
}
