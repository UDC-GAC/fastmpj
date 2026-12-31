package es.udc.gac.fastmpj.xxdev;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.FileReader;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

public class DeviceUtil
{
    /* Data types constants */
    public final static int BYTE_TYPE = 0;
    public final static int INTEGER_TYPE = 1;
    public final static int DOUBLE_TYPE = 2;
    public final static int FLOAT_TYPE = 3;
    public final static int LONG_TYPE = 4;
    public final static int SHORT_TYPE = 5;
    public final static int BOOLEAN_TYPE = 6;
    public final static int CHAR_TYPE = 7;
    public final static int OBJECT_TYPE = 8;

    /* Size data types constants */
    public final static int BYTE_SIZE = Byte.SIZE/8;
    public final static int INTEGER_SIZE = Integer.SIZE/8;
    public final static int DOUBLE_SIZE = Double.SIZE/8;
    public final static int FLOAT_SIZE = Float.SIZE/8;
    public final static int LONG_SIZE = Long.SIZE/8;
    public final static int SHORT_SIZE = Short.SIZE/8;
    public final static int BOOLEAN_SIZE = 1;
    public final static int CHAR_SIZE = Character.SIZE/8;

    private static int rank = -1;
    private static int nprocs = -1;
    private static String hostfile = null;

    public static int getRank()
    {
        if(rank != -1)
            return rank;

        String value = System.getProperty("mpj.rank");

        if(value == null)
            throw new XxDevException("xxdev.Device initialization failed (#1)");

        rank = Integer.parseInt(value);
        return rank;
    }

    public static int getNprocs()
    {
        if (nprocs != -1)
            return nprocs;

        String value = System.getProperty("mpj.nprocs");

        if(value == null)
            throw new XxDevException("xxdev.Device initialization failed (#2)");

        nprocs = Integer.parseInt(value);
        return nprocs;
    }

    /**
     * Largest protocol switch limit of any device: a device sizes its buffers as the limit plus the header of a message, and that sum has to fit in an
     * {@code int}. A device whose resources need a smaller one says so with {@link #getPsl(int, int, int)}.
     */
    public static final int MAX_PSL = 1 << 30;

    private static final System.Logger LOG = System.getLogger(DeviceUtil.class.getName());

    /**
     * The protocol switch limit with the only limits that hold for every device: at least 1 byte and at most {@link #MAX_PSL}.
     *
     * @param defaultPsl the limit of the device, for a user who does not choose one
     */
    public static int getPsl(int defaultPsl)
    {
        return getPsl(defaultPsl, 1, MAX_PSL);
    }

    /**
     * The protocol switch limit that the runtime gave to the rank, brought into the range that the device can work with. This is the one place where
     * the value is checked: a device says what its own resources need and uses the result, instead of each one deciding what to do with a value that
     * is out of range. A value outside the range is replaced by the nearest limit, and the user is told.
     *
     * @param defaultPsl the limit of the device, for a user who does not choose one: the runtime gives a 0 then, because the best value depends on the device
     * @param min smallest limit that the device can work with, at least 1
     * @param max largest limit that the device can work with, at most {@link #MAX_PSL}
     */
    public static int getPsl(int defaultPsl, int min, int max)
    {
        String property = System.getProperty("xxdev.psl");

        if(property == null)
            throw new XxDevException("xxdev.Device initialization failed (#3)");

        int psl = Integer.parseInt(property);

        if(psl == 0)
            return defaultPsl;

        int used = Math.max(Math.max(min, 1), Math.min(psl, Math.min(max, MAX_PSL)));

        if(used != psl)
        {
            String message = "Protocol switch limit " + psl + " is outside the range of the device and was changed to " + used +
                    " (range: " + Math.max(min, 1) + " to " + Math.min(max, MAX_PSL) + " bytes)";

            LOG.log(System.Logger.Level.WARNING, message);

            /* The log is off by default and the user gave this value: every rank reads it, the first one tells (as IBVX did, for each rank, when it changed it) */
            if(Integer.getInteger("mpj.rank", 0) == 0)
                System.err.println("FastMPJ: warning: " + message);
        }

        return used;
    }

    public static String getMachineFile()
    {
        if(hostfile != null)
            return hostfile;

        hostfile = System.getProperty("mpj.hostfile");

        if(hostfile == null)
            throw new XxDevException("xxdev.Device initialization failed (#4)");

        return hostfile;
    }

    public static String getDeviceName()
    {
        String dev = System.getProperty("xxdev.dev");

        if(dev == null)
            throw new XxDevException("xxdev.Device initialization failed (#5)");

        return dev;
    }

    public static int getPort()
    {
        String port = System.getProperty("xxdev.port");

        if(port == null)
            throw new XxDevException("xxdev.Device initialization failed (#6)");

        return Integer.parseInt(port);
    }

    /**
     * @return Array of integers containing the ranks of the processes
     * @throws XxDevException If any error occurs reading the machines file
     */
    public static String[] readMachineFile() throws XxDevException
    {
        String machinesFile = DeviceUtil.getMachineFile();
        int numprocs = DeviceUtil.getNprocs();
        int count = 0;
        String[] processesNames = new String[numprocs];

        try (BufferedReader reader = new BufferedReader(new FileReader(machinesFile)))
        {
            String line = null;

            while (true)
            {
                line = reader.readLine();

                if(line == null)
                    break;

                if (line.startsWith("#") || line.equals(""))
                    continue;

                processesNames[count] = line.trim();
                count++;
            }
        }
        catch (FileNotFoundException e)
        {
            throw new XxDevException("Error with machinefile: <"+ machinesFile + ">. " +
                    "File cannot be found.");
        }
        catch (IOException e)
        {

            throw new XxDevException("Error reading  machinefile: <"+ machinesFile + ">.",e);
        }

        return processesNames;
    }

    /**
     * @return Array of ProcessID containing the IDs of the processes
     * @throws XxDevException If any error occurs
     */
    public static ProcessID[] getPIDs() throws XxDevException
    {
        int numprocs = DeviceUtil.getNprocs();
        ProcessID[] pids = new ProcessID[numprocs];

        for(int i=0;i<nprocs;i++)
            pids[i] = new ProcessID(i);

        return pids;
    }

    /**
     * @param buffer Buffer array
     * @param offset Initial offset in buffer
     * @param count Number of items
     * @return Data type of buffer array
     * @throws XxDevException If any error occurs. This method makes some errors checking
     * 		   with offset and count parameters
     */
    public static int getDatatype(Object buffer, int offset, int count) throws XxDevException
    {
        int type = DeviceUtil.BYTE_TYPE;

        if (offset < 0 || count < 0)
            throw new XxDevException("Offset or count is less than zero!!");

        if (buffer == null)
            throw new XxDevException("Object used for communication is null!!");

        Class<?> cl = buffer.getClass();

        if (cl.isArray())
        {
            /* Written as a subtraction because offset+count overflows an int for values that are far from valid */
            if(count > java.lang.reflect.Array.getLength(buffer) - offset)
                throw new XxDevException("Array overflow!! (Offset <"+offset+">, Count <"+count+">)");

            Class<?> ccl = cl.getComponentType();

            if (ccl.isPrimitive())
            {
                if (ccl == Byte.TYPE) 			type = DeviceUtil.BYTE_TYPE;
                else if (ccl == Integer.TYPE)	type = DeviceUtil.INTEGER_TYPE;
                else if (ccl == Double.TYPE)	type = DeviceUtil.DOUBLE_TYPE;
                else if (ccl == Float.TYPE)		type = DeviceUtil.FLOAT_TYPE;
                else if (ccl == Long.TYPE)		type = DeviceUtil.LONG_TYPE;
                else if (ccl == Short.TYPE)		type = DeviceUtil.SHORT_TYPE;
                else if (ccl == Boolean.TYPE)	type = DeviceUtil.BOOLEAN_TYPE;
                else if (ccl == Character.TYPE)	type = DeviceUtil.CHAR_TYPE;
            }
            else
                type = DeviceUtil.OBJECT_TYPE;
        }
        else
            throw new XxDevException("Object used for communication is not an array!!");

        return type;
    }

    /**
     * @param datatype Primitive data type
     * @return Size of the primitive data type or 0 if is not a primitive type
     * @throws XxDevException If any if the primitive data type specified is
     * 		   unknown
     */
    public static int getDatatypeSize(int datatype) throws XxDevException
    {
        if (datatype == BYTE_TYPE) return BYTE_SIZE;
        else if (datatype == BOOLEAN_TYPE) return BOOLEAN_SIZE;
        else if (datatype == INTEGER_TYPE) return INTEGER_SIZE;
        else if (datatype == FLOAT_TYPE) return FLOAT_SIZE;
        else if (datatype == SHORT_TYPE) return SHORT_SIZE;
        else if (datatype == CHAR_TYPE) return CHAR_SIZE;
        else if (datatype == LONG_TYPE) return LONG_SIZE;
        else if (datatype == DOUBLE_TYPE) return DOUBLE_SIZE;
        else if (datatype == OBJECT_TYPE) return 0;
        else throw new XxDevException("Primitive data type specified unknown!!");
    }

    /**
     * @param buffer Buffer array to get the data
     * @param offset Initial offset in buffer
     * @param count Number of objects to serialize
     * @return Array of bytes containing the serialized data
     * @throws XxDevException If any error occurs during the serialization process
     */
    public static byte[] Serialize(Object buffer, int offset, int count)
    {
        int i;

        try
        {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ObjectOutputStream oos = new ObjectOutputStream(baos);

            for(i=0;i<count;i++)
                oos.writeObject(java.lang.reflect.Array.get(buffer, i+offset));

            oos.flush();
            oos.close();
            return baos.toByteArray();
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
    }

    /**
     * @param bytes Array of bytes containing the serialized data
     * @param buffer Buffer array to put the data
     * @param offset Initial offset in buffer
     * @param count Number of objects to deserialize
     * @return Number of objects deserialized
     * @throws XxDevException If any error occurs during the deserialization process
     */
    public static int Deserialize(byte[] bytes, Object buffer, int offset, int count)
    {
        int i;

        try
        {
            ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
            ObjectInputStream ois = new ObjectInputStream(bais);

            for(i=0;i<count;i++)
            {
                try
                {
                    java.lang.reflect.Array.set(buffer,i+offset,ois.readObject());
                }
                catch (EOFException e)
                {
                    break;
                }
            }
            ois.close();
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
        catch (ClassNotFoundException cnfe)
        {
            throw new XxDevException(cnfe);
        }
        return i;
    }

    /**
     * Like {@link #Deserialize(byte[], Object, int, int)}, and it also tells whether the bytes had more than {@code count}
     * objects: {@code truncated[0]} is set to true if they had, which means that the message was longer than the receive.
     */
    public static int Deserialize(byte[] bytes, Object buffer, int offset, int count, boolean[] truncated)
    {
        int i = 0;

        try
        {
            ByteArrayInputStream bais = new ByteArrayInputStream(bytes);
            ObjectInputStream ois = new ObjectInputStream(bais);
            boolean ended = false;

            for(i=0;i<count;i++)
            {
                try
                {
                    java.lang.reflect.Array.set(buffer,i+offset,ois.readObject());
                }
                catch (EOFException e)
                {
                    ended = true;
                    break;
                }
            }

            if(!ended)
            {
                try
                {
                    ois.readObject();
                    truncated[0] = true;
                }
                catch (EOFException e)
                {
                    /* The message had exactly count objects */
                }
            }

            ois.close();
        }
        catch (IOException ioe)
        {
            throw new XxDevException(ioe);
        }
        catch (ClassNotFoundException cnfe)
        {
            throw new XxDevException(cnfe);
        }
        return i;
    }

    /**
     * @param datatype Primitive data type
     * @return A String object representing the data type
     * @throws XxDevException If any if the data type specified is unknown
     */
    public static String datatype2String(int datatype)
    {
        if (datatype == BYTE_TYPE) return new String("BYTE_TYPE");
        else if (datatype == BOOLEAN_TYPE) return new String("BOOLEAN_TYPE");
        else if (datatype == INTEGER_TYPE) return new String("INTEGER_TYPE");
        else if (datatype == FLOAT_TYPE) return new String("FLOAT_TYPE");
        else if (datatype == SHORT_TYPE) return new String("SHORT_TYPE");
        else if (datatype == CHAR_TYPE) return new String("CHAR_TYPE");
        else if (datatype == LONG_TYPE) return new String("LONG_TYPE");
        else if (datatype == DOUBLE_TYPE) return new String("DOUBLE_TYPE");
        else if (datatype == OBJECT_TYPE) return new String("OBJECT_TYPE");
        else throw new XxDevException("Data type specified unknown!!");
    }
}
