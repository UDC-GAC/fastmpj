package mpi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.NotSerializableException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

class ObjectBasicDatatype extends BasicDatatype
{
    private static final ObjectBasicDatatype instance = new ObjectBasicDatatype();

    private ObjectBasicDatatype()
    {
        super();
        this.setSizeInBytes(0);
        this.Set_name("MPI.OBJECT");
    }

    static ObjectBasicDatatype getInstance()
    {
        return instance;
    }

    @Override
    int packedSize(int count) throws MPIException
    {
            throw new MPIErrType("Is not possible call Pack_size with MPI.OBJECT datatype");
    }

    static byte[] packObject(Object inbuf, int offset, int count) throws MPIException
    {
        Class<?> cl = inbuf.getClass();
        if (cl.isArray())
        {
            Class<?> ccl = cl.getComponentType();

            if (ccl.isPrimitive())
                throw new MPIErrBuffer("Array invalid for packing MPI.OBJECT");

            if(offset+count > java.lang.reflect.Array.getLength(inbuf))
                throw new MPIErrBuffer("Array overflow (packing)!!");
        }

        ByteArrayOutputStream baos;
        ObjectOutputStream oos;

        try
        {
            baos = new ByteArrayOutputStream();
            oos = new ObjectOutputStream(baos);

            if (cl.isArray()) //Array de objetos
            {
                for(int i=0;i<count;i++)
                    oos.writeObject(java.lang.reflect.Array.get(inbuf,i+offset));
            }
            else
            {
                if(offset != 0 || count != 1)
                    throw new MPIErrBuffer("Incorrect offset or count for packing a single object!!");

                oos.writeObject(inbuf);
            }

            oos.flush();
            oos.close();
        }
        catch (NotSerializableException e)
        {
            throw new MPIErrType("An object of the buffer is not Serializable: "+e.getMessage(), e);
        }
        catch (IOException e)
        {
            throw new MPIErrOther(e);
        }
        return baos.toByteArray();
    }

    @Override
    Object createArray(int count) throws MPIException
    {
        return new Object[count];
    }

    @Override
    Class<?> getDatatypeClass()
    {
        return Object.class;
    }

    @Override
    int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException
    {
        byte[] in = ObjectBasicDatatype.packObject(inbuf,offset,count);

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

            if (ccl.isPrimitive())
                throw new MPIErrBuffer("Array invalid for unpacking MPI.OBJECT");

            if(offset+count > java.lang.reflect.Array.getLength(outbuf))
                throw new MPIErrBuffer("Array overflow (unpacking)!!");
        }
        else
            throw new MPIErrBuffer("Object for unpacking MPI.OBJECT is not an array");

        Object[] objs = (Object[])outbuf;
        int size = inbuf.length-position;
        ByteArrayInputStream bais = new ByteArrayInputStream(inbuf, position, size);

        try
        {
            ObjectInputStream ois = new ObjectInputStream(bais);


            for(int i=0;i<count;i++)
                objs[i+offset]=ois.readObject();

            ois.close();
        }
        catch (IOException e)
        {
            throw new MPIErrBuffer("Out of bounds in inbuf buffer (unpacking)!!");
        }
        catch (ClassNotFoundException ce)
        {
            throw new MPIErrOther("Error unpacking MPI.OBJECT",ce);
        }
        /*
         * The number of bytes unpacked for MPI.OBJECT is a tricky problem
         * We can use the packObject method, but it is very inefficient
         * because that method serializes again
         * We can calculate this number like this:
         * Size of buffer used for create the ByteArrayInputStream
         * (size of inbuf buffer minus position, variable size in the code)
         * minus the number of bytes still available in the ByteArrayInputStream
         * after count objects are readed from it
         * This form seems to be OK at the moment
         */
        int unpackedSize=size-bais.available();

        return unpackedSize;
    }
}
