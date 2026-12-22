package mpi;

class UbBasicDatatype extends BasicDatatype
{
    private static final UbBasicDatatype instance = new UbBasicDatatype();

    private UbBasicDatatype()
    {
        this.setSize(0);
        this.setSizeInBytes(0);
        this.Set_name("MPI.UB");
        this.setLb(0);
        this.setUb(0);
        this.setExtent(this.getUb()-this.getLb());
    }

    @Override
    Bounds bounds()
    {
        return Bounds.ubMarker();
    }

    static UbBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    int packedSize(int count) throws MPIException
    {
            throw new MPIErrType("Is not possible call Pack_size with MPI.UB datatype");
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        throw new MPIErrType("Is not possible creates an array with MPI.UB datatype");
    }

    @Override
    Class<?> getDatatypeClass()
    {
        throw new MPIErrType("Is not possible obtain the class type for MPI.UB datatype");
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        throw new MPIErrType("Is not possible packing for MPI.UB datatype");
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        throw new MPIErrType("Is not possible unpacking for MPI.UB datatype");
    }
}
