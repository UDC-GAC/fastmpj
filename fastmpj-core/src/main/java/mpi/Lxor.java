package mpi;

class Lxor extends Op
{
    private static final Lxor instance = new Lxor();

    private Lxor()
    {
        super(true);
    }

    static Lxor getInstance()
    {
        return instance;
    }

    @Override
    void perform(Object inbuf, int inoffset, Object outbuf, int outoffset,
            int count, Datatype datatype)
    {
        if(datatype == MPI.BYTE)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.BYTE");
        else if(datatype == MPI.CHAR)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.CHAR");
        else if(datatype == MPI.SHORT)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.SHORT");
        else if(datatype == MPI.BOOLEAN)
            this.perform((boolean[])inbuf, inoffset, (boolean[])outbuf, outoffset, count);
        else if(datatype == MPI.INT)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.INT");
        else if(datatype == MPI.LONG)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.LONG");
        else if(datatype == MPI.FLOAT)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.FLOAT");
        else if(datatype == MPI.DOUBLE)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.DOUBLE");
        else if(datatype == MPI.OBJECT)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.OBJECT");
        else if(datatype == MPI.PACKED)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.PACKED");
        else if(datatype == MPI.SHORT2)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.SHORT2");
        else if(datatype == MPI.INT2)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.INT2");
        else if(datatype == MPI.LONG2)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.LONG2");
        else if(datatype == MPI.FLOAT2)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.FLOAT2");
        else if(datatype == MPI.DOUBLE2)
            throw new MPIErrOp("Operator MPI.LXOR cannot be applied to MPI.DOUBLE2");
        else
            throw new MPIErrOp("Datatype unknown");

    }

    private void perform(boolean[] inbuf, int inoffset, boolean[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i] = inbuf[i] ^ outbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i] = inbuf[inoffset+i] ^ outbuf[outoffset+i];
        }
    }
}
