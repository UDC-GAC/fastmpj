package mpi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

class BooleanBasicDatatype extends BasicDatatype
{
    private static final BooleanBasicDatatype instance = new BooleanBasicDatatype();

    private BooleanBasicDatatype()
    {
        super();
        //primitive boolean doesn't exist
        this.setSizeInBytes(1);
        this.Set_name("MPI.BOOLEAN");
    }

    static BooleanBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return new boolean[count];
    }

    @Override
    Class<?> getDatatypeClass()
    {
        return Boolean.TYPE;
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        Class<?> cl = inbuf.getClass();
        if (cl.isArray())
        {
            Class<?> ccl = cl.getComponentType();

            if (!ccl.isPrimitive() || ccl != Boolean.TYPE)
                throw new MPIErrBuffer("Array invalid for packing MPI.BOOLEAN");

            if(offset+count > java.lang.reflect.Array.getLength(inbuf))
                throw new MPIErrBuffer("Array overflow (packing)!!");
        }
        else
            throw new MPIErrBuffer("Object for packing MPI.BOOLEAN is not an array");

        boolean[] booleans = (boolean[])inbuf;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);

        try
        {
            for(int i=0;i<count;i++)
                dos.writeBoolean(booleans[i+offset]);

            dos.flush();
            dos.close();
        } catch (IOException e)
        {
            throw new MPIErrIntern(e);
        }
        byte[] in = bos.toByteArray();

        if(in.length > (outbuf.length-position))
            throw new MPIErrBuffer("Out of bounds in outbuf buffer (packing)!!");

        System.arraycopy(in, 0, outbuf, position, in.length);

        return in.length;
    }

    @Override
    int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException
    {
        Class<?> cl = outbuf.getClass();
        if (cl.isArray())
        {
            Class<?> ccl = cl.getComponentType();

            if (!ccl.isPrimitive() || ccl != Boolean.TYPE)
                throw new MPIErrBuffer("Array invalid for unpacking MPI.BOOLEAN");

            if(offset+count > java.lang.reflect.Array.getLength(outbuf))
                throw new MPIErrBuffer("Array overflow (unpacking)!!");
        }
        else
            throw new MPIErrBuffer("Object for unpacking MPI.BOOLEAN is not an array");

        boolean[] booleans = (boolean[])outbuf;
        ByteArrayInputStream bis = new ByteArrayInputStream(inbuf, position, inbuf.length-position);
        DataInputStream dis = new DataInputStream(bis);

        try
        {
            for(int i=0;i<count;i++)
                booleans[i+offset]=dis.readBoolean();

            dis.close();
        } catch (IOException e)
        {
            throw new MPIErrBuffer("Out of bounds in inbuf buffer (unpacking)!!");
        }
        return this.packedSize(count);
    }
}
