package mpi;

class ByteBasicDatatype extends BasicDatatype
{
    private static final ByteBasicDatatype instance = new ByteBasicDatatype();

    private ByteBasicDatatype()
    {
        super();
        this.setSizeInBytes(Byte.SIZE/8);
        this.Set_name("MPI.BYTE");
    }

    static ByteBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return new byte[count];
    }

    @Override
    Class<?> getDatatypeClass()
    {
        return Byte.TYPE;
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        Class<?> cl = inbuf.getClass();
        if (cl.isArray())
        {
            Class<?> ccl = cl.getComponentType();

            if (!ccl.isPrimitive() || ccl != Byte.TYPE)
                throw new MPIErrBuffer("Array invalid for packing MPI.BYTE");

            if(offset+count > java.lang.reflect.Array.getLength(inbuf))
                throw new MPIErrBuffer("Array overflow (packing)!!");
        }
        else
            throw new MPIErrBuffer("Object for packing MPI.BYTE is not an array");

        byte[] bytes = (byte[])inbuf;

        if(count > (outbuf.length-position))
            throw new MPIErrBuffer("Out of bounds in outbuf buffer (packing)!!");

        System.arraycopy(bytes, offset, outbuf, position, count);

        return count;
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        Class<?> cl = outbuf.getClass();
        if (cl.isArray())
        {
            Class<?> ccl = cl.getComponentType();

            if (!ccl.isPrimitive() || ccl != Byte.TYPE)
                throw new MPIErrBuffer("Array invalid for unpacking MPI.BYTE");

            if(offset+count > java.lang.reflect.Array.getLength(outbuf))
                throw new MPIErrBuffer("Array overflow (unpacking)!!");
        }
        else
            throw new MPIErrBuffer("Object for unpacking MPI.BYTE is not an array");

        byte[] bytes = (byte[])outbuf;

        if(count > (inbuf.length-position))
            throw new MPIErrBuffer("Out of bounds in inbuf buffer (unpacking)!!");

        System.arraycopy(inbuf, position, bytes, offset, count);

        return count;
    }
}
