package mpi;

class LbBasicDatatype extends BasicDatatype
{
    private static final LbBasicDatatype instance = new LbBasicDatatype();

    private LbBasicDatatype()
    {
        this.setSize(0);
        this.setSizeInBytes(0);
        this.Set_name("MPI.LB");
        this.setLb(0);
        this.setUb(1);
        this.setExtent(this.getUb()-this.getLb());
    }

    @Override
    Bounds bounds()
    {
        return Bounds.lbMarker();
    }

    static LbBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    int packedSize(int count) throws MPIException
    {
            throw new MPIErrType("Is not possible call Pack_size with MPI.LB datatype");
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        throw new MPIErrType("Is not possible creates an array with MPI.LB datatype");
    }

    @Override
    Class<?> getDatatypeClass()
    {
        throw new MPIErrType("Is not possible obtain the class type for MPI.LB datatype");
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        throw new MPIErrType("Is not possible packing for MPI.LB datatype");
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        throw new MPIErrType("Is not possible unpacking for MPI.LB datatype");
    }
}
