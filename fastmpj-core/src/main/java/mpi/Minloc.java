package mpi;

class Minloc extends Op
{
    private static final Minloc instance = new Minloc();

    private Minloc()
    {
        super(true);
    }

    static Minloc getInstance()
    {
        return instance;
    }

    @Override
    void perform(Object inbuf, int inoffset, Object outbuf, int outoffset,
            int count, Datatype datatype)
    {
        if(datatype == MPI.BYTE)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.BYTE");
        else if(datatype == MPI.CHAR)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.CHAR");
        else if(datatype == MPI.SHORT)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.SHORT");
        else if(datatype == MPI.BOOLEAN)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.BOOLEAN");
        else if(datatype == MPI.INT)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.INT");
        else if(datatype == MPI.LONG)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.LONG");
        else if(datatype == MPI.FLOAT)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.FLOAT");
        else if(datatype == MPI.DOUBLE)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.DOUBLE");
        else if(datatype == MPI.OBJECT)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.OBJECT");
        else if(datatype == MPI.PACKED)
            throw new MPIErrOp("Operator MPI.MINLOC cannot be applied to MPI.PACKED");
        else if(datatype == MPI.SHORT2)
            this.perform((short[])inbuf, inoffset, (short[])outbuf, outoffset, count);
        else if(datatype == MPI.INT2)
            this.perform((int[])inbuf, inoffset, (int[])outbuf, outoffset, count);
        else if(datatype == MPI.LONG2)
            this.perform((long[])inbuf, inoffset, (long[])outbuf, outoffset, count);
        else if(datatype == MPI.FLOAT2)
            this.perform((float[])inbuf, inoffset, (float[])outbuf, outoffset, count);
        else if(datatype == MPI.DOUBLE2)
            this.perform((double[])inbuf, inoffset, (double[])outbuf, outoffset, count);
        else
            throw new MPIErrOp("Datatype unknown");
    }

    private void perform(short[] inbuf, int inoffset, short[] outbuf, int outoffset, int count)
    {
        short [] in_array = inbuf;
        short [] out_array = outbuf;
        int indisp  = inoffset;
        int outdisp = outoffset;

        for (int i = 0; i < count; i++, indisp += 2, outdisp += 2)
        {
            short inval  = in_array[indisp];
            short outval = out_array[outdisp];

            if(inval < outval)
            {
                out_array[outdisp] = inval;
                out_array[outdisp+1] = in_array[indisp+1];
            }
            else if(inval == outval)
            {
                short inloc = in_array[indisp+1];

                if(inloc < out_array[outdisp+1])
                    out_array[outdisp+1] = inloc;
            }
        }
    }

    private void perform(int[] inbuf, int inoffset, int[] outbuf, int outoffset, int count)
    {
        int [] in_array = inbuf;
        int [] out_array = outbuf;
        int indisp  = inoffset;
        int outdisp = outoffset;

        for (int i = 0; i < count; i++, indisp += 2, outdisp += 2)
        {
            int inval  = in_array[indisp];
            int outval = out_array[outdisp];

            if(inval < outval)
            {
                out_array[outdisp] = inval;
                out_array[outdisp+1] = in_array[indisp+1];
            }
            else if(inval == outval)
            {
                int inloc = in_array[indisp+1];

                if(inloc < out_array[outdisp+1])
                    out_array[outdisp+1] = inloc;
            }
        }
    }

    private void perform(long[] inbuf, int inoffset, long[] outbuf, int outoffset, int count)
    {
        long [] in_array = inbuf;
        long [] out_array = outbuf;
        int indisp  = inoffset;
        int outdisp = outoffset;

        for (int i = 0; i < count; i++, indisp += 2, outdisp += 2)
        {
            long inval  = in_array[indisp];
            long outval = out_array[outdisp];

            if(inval < outval)
            {
                out_array [outdisp] = inval;
                out_array [outdisp+1] = in_array[indisp+1];
            }
            else if(inval == outval)
            {
                long inloc = in_array[indisp+1];

                if(inloc < out_array[outdisp+1])
                    out_array[outdisp+1] = inloc;
            }
        }
    }

    private void perform(float[] inbuf, int inoffset, float[] outbuf, int outoffset, int count)
    {
        float [] in_array = inbuf;
        float [] out_array = outbuf;
        int indisp  = inoffset;
        int outdisp = outoffset;

        for (int i = 0; i < count; i++, indisp += 2, outdisp += 2)
        {
            float inval  = in_array[indisp];
            float outval = out_array[outdisp];

            if(inval < outval)
            {
                out_array[outdisp] = inval;
                out_array[outdisp+1] = in_array[indisp+1];
            }
            else if(inval == outval)
            {
                float inloc = in_array[indisp+1];

                if(inloc < out_array[outdisp+1])
                    out_array[outdisp+1] = inloc;
            }
        }
    }

    private void perform(double[] inbuf, int inoffset, double[] outbuf, int outoffset, int count)
    {
        double [] in_array = inbuf;
        double [] out_array = outbuf;
        int indisp  = inoffset;
        int outdisp = outoffset;

        for (int i = 0; i < count; i++, indisp += 2, outdisp += 2)
        {
            double inval  = in_array[indisp];
            double outval = out_array[outdisp];

            if(inval < outval)
            {
                out_array[outdisp] = inval;
                out_array[outdisp+1] = in_array[indisp+1];
            }
            else if(inval == outval)
            {
                double inloc = in_array[indisp+1];

                if(inloc < out_array[outdisp+1])
                    out_array[outdisp+1] = inloc;
            }
        }
    }
}
