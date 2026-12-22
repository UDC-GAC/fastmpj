package mpi;

/* MPI.PACKED holds the bytes of packed data, and its elements are Java bytes (mpiJava 1.2 3.2), so it behaves as MPI.BYTE in sends, Pack, Unpack and Pack_size;
 * only the reductions refuse it */
class PackedBasicDatatype extends BasicDatatype
{
    private static final PackedBasicDatatype instance = new PackedBasicDatatype();
    private static final ByteBasicDatatype bytes = ByteBasicDatatype.getInstance();

    private PackedBasicDatatype()
    {
        super();
        this.setSizeInBytes(Byte.SIZE/8);
        this.Set_name("MPI.PACKED");
    }

    static PackedBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return bytes.createArray(count);
    }

    @Override
    Class<?> getDatatypeClass()
    {
        return bytes.getDatatypeClass();
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        return bytes.pack(inbuf, offset, count, outbuf, position);
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        return bytes.unpack(inbuf, position, outbuf, offset, count);
    }
}
