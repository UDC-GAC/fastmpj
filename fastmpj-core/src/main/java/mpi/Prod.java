package mpi;

class Prod extends Op
{
    private static final Prod instance = new Prod();

    private Prod()
    {
        super(true);
    }

    static Prod getInstance()
    {
        return instance;
    }

    @Override
    void perform(Object inbuf, int inoffset, Object outbuf, int outoffset,
            int count, Datatype datatype)
    {
        if(datatype == MPI.BYTE)
            this.perform((byte[])inbuf, inoffset, (byte[])outbuf, outoffset, count);
        else if(datatype == MPI.CHAR)
            this.perform((char[])inbuf, inoffset, (char[])outbuf, outoffset, count);
        else if(datatype == MPI.SHORT)
            this.perform((short[])inbuf, inoffset, (short[])outbuf, outoffset, count);
        else if(datatype == MPI.BOOLEAN)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.BOOLEAN");
        else if(datatype == MPI.INT)
            this.perform((int[])inbuf, inoffset, (int[])outbuf, outoffset, count);
        else if(datatype == MPI.LONG)
            this.perform((long[])inbuf, inoffset, (long[])outbuf, outoffset, count);
        else if(datatype == MPI.FLOAT)
            this.perform((float[])inbuf, inoffset, (float[])outbuf, outoffset, count);
        else if(datatype == MPI.DOUBLE)
            this.perform((double[])inbuf, inoffset, (double[])outbuf, outoffset, count);
        else if(datatype == MPI.OBJECT)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.OBJECT");
        else if(datatype == MPI.PACKED)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.PACKED");
        else if(datatype == MPI.SHORT2)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.SHORT2");
        else if(datatype == MPI.INT2)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.INT2");
        else if(datatype == MPI.LONG2)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.LONG2");
        else if(datatype == MPI.FLOAT2)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.FLOAT2");
        else if(datatype == MPI.DOUBLE2)
            throw new MPIErrOp("Operator MPI.PROD cannot be applied to MPI.DOUBLE2");
        else
            throw new MPIErrOp("Datatype unknown");
    }

    private void perform(byte[] inbuf, int inoffset, byte[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(char[] inbuf, int inoffset, char[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(short[] inbuf, int inoffset, short[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(int[] inbuf, int inoffset, int[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(long[] inbuf, int inoffset, long[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(float[] inbuf, int inoffset, float[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }

    private void perform(double[] inbuf, int inoffset, double[] outbuf, int outoffset, int count)
    {
        if(inoffset == outoffset)
        {
            for(int i=inoffset; i<inoffset+count; i++)
                outbuf[i]*=inbuf[i];
        }
        else
        {
            for(int i=0; i<count; i++)
                outbuf[outoffset+i]*=inbuf[inoffset+i];
        }
    }
}
