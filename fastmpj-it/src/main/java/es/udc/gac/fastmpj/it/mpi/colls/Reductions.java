package es.udc.gac.fastmpj.it.mpi.colls;

import java.lang.reflect.Array;

import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Op;
import mpi.User_function;

/**
 * What the reduction programs need: the predefined operations with the types that each one accepts (MPI-1.1 4.9.2), the
 * contribution of a rank (small values, so that the results are exact whatever the order of the operations), the
 * result that the library has to give, computed by folding the contributions in the order of the ranks, and two
 * operations defined by the user: a commutative one and a non commutative one (the product of 2 x 2 matrices),
 * which makes the library respect the order of the ranks.
 */
final class Reductions
{
    private Reductions()
    {}

    enum Kind
    {
        MAX, MIN, SUM, PROD, LAND, LOR, LXOR, BAND, BOR, BXOR, MAXLOC, MINLOC
    }

    /** An operation and the types that it is applied to. */
    static final class Predefined
    {
        final Kind kind;
        final Op op;
        final Datatype[] types;

        Predefined(Kind kind, Op op, Datatype... types)
        {
            this.kind = kind;
            this.op = op;
            this.types = types;
        }

        @Override
        public String toString()
        {
            return kind.toString();
        }
    }

    private static final Datatype[] NUMBERS = {MPI.SHORT, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE};
    private static final Datatype[] INTEGERS = {MPI.BYTE, MPI.SHORT, MPI.INT, MPI.LONG};
    private static final Datatype[] PAIRS = {MPI.SHORT2, MPI.INT2, MPI.LONG2, MPI.FLOAT2, MPI.DOUBLE2};

    static final Predefined[] PREDEFINED = {new Predefined(Kind.MAX, MPI.MAX, NUMBERS), new Predefined(Kind.MIN, MPI.MIN, NUMBERS), new Predefined(Kind.SUM, MPI.SUM, NUMBERS),
            new Predefined(Kind.PROD, MPI.PROD, NUMBERS), new Predefined(Kind.LAND, MPI.LAND, MPI.BOOLEAN), new Predefined(Kind.LOR, MPI.LOR, MPI.BOOLEAN),
            new Predefined(Kind.LXOR, MPI.LXOR, MPI.BOOLEAN), new Predefined(Kind.BAND, MPI.BAND, INTEGERS), new Predefined(Kind.BOR, MPI.BOR, INTEGERS),
            new Predefined(Kind.BXOR, MPI.BXOR, INTEGERS), new Predefined(Kind.MAXLOC, MPI.MAXLOC, PAIRS), new Predefined(Kind.MINLOC, MPI.MINLOC, PAIRS)};

    /** The number of elements of an array of {@code n} items of the type: a pair has two. */
    static int elements(Datatype type, int n)
    {
        return type == MPI.SHORT2 || type == MPI.INT2 || type == MPI.LONG2 || type == MPI.FLOAT2 || type == MPI.DOUBLE2 ? 2 * n : n;
    }

    static String name(Datatype type)
    {
        return type == MPI.SHORT2 ? "SHORT2" : type == MPI.INT2 ? "INT2" : type == MPI.LONG2 ? "LONG2" : type == MPI.FLOAT2 ? "FLOAT2" : type == MPI.DOUBLE2 ? "DOUBLE2" : es.udc.gac.fastmpj.it.mpi.Values.name(type);
    }

    private static Object newArray(Datatype type, int length)
    {
        if(type == MPI.BYTE)
            return new byte[length];
        if(type == MPI.SHORT || type == MPI.SHORT2)
            return new short[length];
        if(type == MPI.INT || type == MPI.INT2)
            return new int[length];
        if(type == MPI.LONG || type == MPI.LONG2)
            return new long[length];
        if(type == MPI.FLOAT || type == MPI.FLOAT2)
            return new float[length];
        if(type == MPI.DOUBLE || type == MPI.DOUBLE2)
            return new double[length];
        if(type == MPI.BOOLEAN)
            return new boolean[length];

        throw new IllegalArgumentException("Not a type of a reduction: " + type);
    }

    /** An array of {@code n} items of the type with the default value (the receive buffers). */
    static Object blank(Datatype type, int n)
    {
        return newArray(type, elements(type, n));
    }

    private static void set(Object array, int i, double value)
    {
        Class<?> c = array.getClass().getComponentType();

        if(c == byte.class)
            Array.setByte(array, i, (byte) (long) value);
        else if(c == short.class)
            Array.setShort(array, i, (short) (long) value);
        else if(c == int.class)
            Array.setInt(array, i, (int) (long) value);
        else if(c == long.class)
            Array.setLong(array, i, (long) value);
        else if(c == float.class)
            Array.setFloat(array, i, (float) value);
        else
            Array.setDouble(array, i, value);
    }

    private static void setLong(Object array, int i, long value)
    {
        Class<?> c = array.getClass().getComponentType();

        if(c == byte.class)
            Array.setByte(array, i, (byte) value);
        else if(c == short.class)
            Array.setShort(array, i, (short) value);
        else if(c == int.class)
            Array.setInt(array, i, (int) value);
        else
            Array.setLong(array, i, value);
    }

    private static boolean isFloating(Object array)
    {
        Class<?> c = array.getClass().getComponentType();

        return c == float.class || c == double.class;
    }

    private static double number(Object array, int i)
    {
        return ((Number) Array.get(array, i)).doubleValue();
    }

    private static long integer(Object array, int i)
    {
        return ((Number) Array.get(array, i)).longValue();
    }

    /** What rank {@code rank} contributes: {@code n} items, with values that depend on the rank, the position and the salt. */
    static Object contribution(Kind kind, Datatype type, int n, int rank, int salt)
    {
        Object array = blank(type, n);

        for(int i = 0; i < n; i++)
        {
            switch(kind)
            {
                case MAXLOC:
                case MINLOC:
                    set(array, 2 * i, (rank * 7 + i * 3 + salt) % 5);
                    set(array, 2 * i + 1, rank);
                    break;
                case LAND:
                case LOR:
                case LXOR:
                    Array.setBoolean(array, i, (rank + i + salt) % 3 != 0);
                    break;
                case BAND:
                case BOR:
                case BXOR:
                    setLong(array, i, ((rank + 1) * 0x1234567L + i * 0x10001L + salt * 0x3F3L + 0x55AAL) ^ (0xF0F0F0F0L << (rank % 3)));
                    break;
                case PROD:
                    set(array, i, (isFloating(array) ? 0.5 : 1) * ((rank * 3 + i + salt) % 3 + 1));
                    break;
                default:
                    set(array, i, (isFloating(array) ? 0.5 : 1) * (((rank * 5 + i * 3 + salt) % 9) - 4));
            }
        }

        return array;
    }

    /** {@code a (op) b}, item by item (the order matters only for the pairs that tie, and for the user operations). */
    static Object combine(Kind kind, Object a, Object b)
    {
        int length = Array.getLength(a);
        Object result = Array.newInstance(a.getClass().getComponentType(), length);

        if(kind == Kind.MAXLOC || kind == Kind.MINLOC)
        {
            for(int i = 0; i < length; i += 2)
            {
                double va = number(a, i), vb = number(b, i), ia = number(a, i + 1), ib = number(b, i + 1);
                boolean first = kind == Kind.MAXLOC ? va > vb || (va == vb && ia < ib) : va < vb || (va == vb && ia < ib);

                set(result, i, first ? va : vb);
                set(result, i + 1, first ? ia : ib);
            }

            return result;
        }

        for(int i = 0; i < length; i++)
        {
            if(result instanceof boolean[])
            {
                boolean x = Array.getBoolean(a, i), y = Array.getBoolean(b, i);

                Array.setBoolean(result, i, kind == Kind.LAND ? x && y : kind == Kind.LOR ? x || y : x ^ y);
            }
            else if(isFloating(a))
            {
                double x = number(a, i), y = number(b, i);

                set(result, i, kind == Kind.MAX ? Math.max(x, y) : kind == Kind.MIN ? Math.min(x, y) : kind == Kind.SUM ? x + y : x * y);
            }
            else
            {
                long x = integer(a, i), y = integer(b, i);

                setLong(result, i, kind == Kind.MAX ? Math.max(x, y) : kind == Kind.MIN ? Math.min(x, y) : kind == Kind.SUM ? x + y : kind == Kind.PROD ? x * y
                        : kind == Kind.BAND ? x & y : kind == Kind.BOR ? x | y : x ^ y);
            }
        }

        return result;
    }

    /** The reduction of the contributions of the ranks {@code from} to {@code to}, folded in the order of the ranks. */
    static Object fold(Kind kind, Datatype type, int n, int from, int to, int salt)
    {
        Object result = contribution(kind, type, n, from, salt);

        for(int rank = from + 1; rank <= to; rank++)
            result = combine(kind, result, contribution(kind, type, n, rank, salt));

        return result;
    }

    /** An array with {@code before} default elements, then the contribution, then {@code after} default elements. */
    static Object padded(Object contribution, int before, int after)
    {
        Object array = Array.newInstance(contribution.getClass().getComponentType(), before + Array.getLength(contribution) + after);

        System.arraycopy(contribution, 0, array, before, Array.getLength(contribution));
        return array;
    }

    /**
     * Checks that the {@code expected} elements are in {@code actual} from {@code offset} and that the {@code before} elements
     * before and the {@code after} elements after still have the default value.
     */
    static void check(Object expected, Object actual, int offset, int before, int after, String what)
    {
        int length = Array.getLength(expected);
        Object window = Array.newInstance(expected.getClass().getComponentType(), length);

        System.arraycopy(actual, offset, window, 0, length);
        es.udc.gac.fastmpj.it.mpi.Check.equal(expected, window, what);

        Object blankBefore = Array.newInstance(expected.getClass().getComponentType(), before), blankAfter = Array.newInstance(expected.getClass().getComponentType(), after);
        Object seenBefore = Array.newInstance(expected.getClass().getComponentType(), before), seenAfter = Array.newInstance(expected.getClass().getComponentType(), after);

        System.arraycopy(actual, offset - before, seenBefore, 0, before);
        System.arraycopy(actual, offset + length, seenAfter, 0, after);
        es.udc.gac.fastmpj.it.mpi.Check.equal(blankBefore, seenBefore, what + ": what is before the result");
        es.udc.gac.fastmpj.it.mpi.Check.equal(blankAfter, seenAfter, what + ": what is after the result");
    }

    // ---- The operations of the user

    /** {@code inout = in + inout} on long arrays: commutative. */
    static final Op USER_SUM = userOp(new User_function()
    {
        @Override
        public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
        {
            long[] in = (long[]) invec, inout = (long[]) inoutvec;

            for(int i = 0; i < count; i++)
                inout[inoutoffset + i] += in[inoffset + i];
        }
    }, true);

    static final long MODULUS = 1_000_003L;

    /**
     * {@code inout = in x inout} with 2 x 2 matrices (four longs each) modulo a prime: associative and not commutative, so
     * the result depends on the order in which the library combines the contributions (the lower ranks first).
     */
    static final Op USER_MATRIX = userOp(new User_function()
    {
        @Override
        public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
        {
            long[] in = (long[]) invec, inout = (long[]) inoutvec;

            for(int m = 0; m < count / 4; m++)
            {
                long[] product = multiply(in, inoffset + 4 * m, inout, inoutoffset + 4 * m);

                System.arraycopy(product, 0, inout, inoutoffset + 4 * m, 4);
            }
        }
    }, false);

    private static Op userOp(User_function function, boolean commutes)
    {
        try
        {
            return new Op(function, commutes);
        }
        catch(MPIException e)
        {
            throw new IllegalStateException(e);
        }
    }

    static long[] multiply(long[] a, int ao, long[] b, int bo)
    {
        return new long[] {(a[ao] * b[bo] + a[ao + 1] * b[bo + 2]) % MODULUS, (a[ao] * b[bo + 1] + a[ao + 1] * b[bo + 3]) % MODULUS,
                (a[ao + 2] * b[bo] + a[ao + 3] * b[bo + 2]) % MODULUS, (a[ao + 2] * b[bo + 1] + a[ao + 3] * b[bo + 3]) % MODULUS};
    }

    /** The matrices that rank {@code rank} contributes: {@code m} of them, with entries from 1 to 9. */
    static long[] matrices(int m, int rank, int salt)
    {
        long[] array = new long[4 * m];

        for(int i = 0; i < array.length; i++)
            array[i] = (rank * 3 + i * 5 + salt) % 9 + 1;

        return array;
    }

    /** The product of the matrices of the ranks {@code from} to {@code to}, in that order. */
    static long[] matrixFold(int m, int from, int to, int salt)
    {
        long[] result = matrices(m, from, salt);

        for(int rank = from + 1; rank <= to; rank++)
        {
            long[] next = matrices(m, rank, salt);

            for(int i = 0; i < m; i++)
                System.arraycopy(multiply(result, 4 * i, next, 4 * i), 0, result, 4 * i, 4);
        }

        return result;
    }

    /** The sums of the contributions of the ranks {@code from} to {@code to}. */
    static long[] sumFold(int n, int from, int to, int salt)
    {
        long[] result = new long[n];

        for(int rank = from; rank <= to; rank++)
            for(int i = 0; i < n; i++)
                result[i] += (rank + 1) * 1000L + i * 7 + salt;

        return result;
    }

    static long[] sums(int n, int rank, int salt)
    {
        return sumFold(n, rank, rank, salt);
    }
}
