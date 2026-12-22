package es.udc.gac.fastmpj.it.mpi;

import java.lang.reflect.Array;

import mpi.Datatype;
import mpi.MPI;

/**
 * The data that the programs send, for every basic type: values that depend on a seed and on the position, so that a
 * message of one kind cannot be taken for another and an element that is in the wrong place shows. They are exact
 * (no rounding), so they are compared with {@code equals}.
 */
public final class Values
{
    /** The basic types that a message can carry (all but {@code PACKED}, {@code LB} and {@code UB}). */
    public static final Datatype[] TYPES = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.BOOLEAN, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE, MPI.OBJECT};

    private static final String[] NAMES = {"BYTE", "CHAR", "SHORT", "BOOLEAN", "INT", "LONG", "FLOAT", "DOUBLE", "OBJECT"};

    private Values()
    {}

    public static String name(Datatype type)
    {
        for(int i = 0; i < TYPES.length; i++)
            if(TYPES[i] == type)
                return NAMES[i];

        throw new IllegalArgumentException("Not a basic type: " + type);
    }

    /** An array of {@code n} elements of the type with the values of {@code seed}. */
    public static Object make(Datatype type, int n, int seed)
    {
        if(type == MPI.BYTE)
        {
            byte[] a = new byte[n];

            for(int i = 0; i < n; i++)
                a[i] = (byte) (seed * 31 + i * 7 + 1);

            return a;
        }
        if(type == MPI.CHAR)
        {
            char[] a = new char[n];

            for(int i = 0; i < n; i++)
                a[i] = (char) (33 + (seed * 7 + i * 3) % 90);

            return a;
        }
        if(type == MPI.SHORT)
        {
            short[] a = new short[n];

            for(int i = 0; i < n; i++)
                a[i] = (short) (seed * 131 + i * 17 + 1);

            return a;
        }
        if(type == MPI.BOOLEAN)
        {
            boolean[] a = new boolean[n];

            for(int i = 0; i < n; i++)
                a[i] = (seed + i) % 3 != 1;

            return a;
        }
        if(type == MPI.INT)
        {
            int[] a = new int[n];

            for(int i = 0; i < n; i++)
                a[i] = seed * 1000003 + i * 7919 + 1;

            return a;
        }
        if(type == MPI.LONG)
        {
            long[] a = new long[n];

            for(int i = 0; i < n; i++)
                a[i] = ((long) seed << 33) + i * 104729L + 1;

            return a;
        }
        if(type == MPI.FLOAT)
        {
            float[] a = new float[n];

            for(int i = 0; i < n; i++)
                a[i] = seed + i * 0.5f + 0.25f;

            return a;
        }
        if(type == MPI.DOUBLE)
        {
            double[] a = new double[n];

            for(int i = 0; i < n; i++)
                a[i] = seed * 1000.0 + i * 0.25 + 0.125;

            return a;
        }
        if(type == MPI.OBJECT)
        {
            Object[] a = new Object[n];

            for(int i = 0; i < n; i++)
                a[i] = "m" + seed + ":" + i;

            return a;
        }

        throw new IllegalArgumentException("Not a basic type: " + type);
    }

    /** An array of {@code n} elements with the default value of the type (zero, false, null): what a receive must leave untouched. */
    public static Object blank(Datatype type, int n)
    {
        return type == MPI.OBJECT ? new Object[n] : Array.newInstance(make(type, 0, 0).getClass().getComponentType(), n);
    }

    /** Checks that {@code count} elements of {@code expected} from {@code expectedOffset} are those of {@code actual} from {@code actualOffset}. */
    public static void equal(Datatype type, Object expected, int expectedOffset, Object actual, int actualOffset, int count, String what)
    {
        Object e = Array.newInstance(expected.getClass().getComponentType(), count), a = Array.newInstance(actual.getClass().getComponentType(), count);

        System.arraycopy(expected, expectedOffset, e, 0, count);
        System.arraycopy(actual, actualOffset, a, 0, count);
        Check.equal(e, a, what + " (" + name(type) + ")");
    }
}
