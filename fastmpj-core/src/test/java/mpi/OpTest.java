package mpi;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The predefined reduction operations (MPI-1.1 4.9.2, mpiJava 1.2 4.9): {@code Op.perform(in, inoffset, inout, inoutoffset, count, type)} leaves {@code in (op) inout} in
 * {@code inout}, item by item, without touching anything outside of {@code count} items from the offsets. Each operation accepts only some types and refuses
 * the others with an {@link MPIException}.
 */
class OpTest
{
    /** The sentinel around the items: it fits every type, so a write outside of the range is seen. */
    private static final int GUARD = 99;

    private static final Datatype[] SIMPLE = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.BOOLEAN, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE};
    private static final Datatype[] PAIRS = {MPI.SHORT2, MPI.INT2, MPI.LONG2, MPI.FLOAT2, MPI.DOUBLE2};
    private static final Datatype[] NUMBERS = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE};
    private static final Datatype[] INTEGERS = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.INT, MPI.LONG};

    private static final Op[] PREDEFINED = {MPI.MAX, MPI.MIN, MPI.SUM, MPI.PROD, MPI.LAND, MPI.LOR, MPI.LXOR, MPI.BAND, MPI.BOR, MPI.BXOR, MPI.MAXLOC, MPI.MINLOC};
    private static final String[] NAMES = {"MAX", "MIN", "SUM", "PROD", "LAND", "LOR", "LXOR", "BAND", "BOR", "BXOR", "MAXLOC", "MINLOC"};

    private static Datatype[] accepted(Op op)
    {
        if(op == MPI.LAND || op == MPI.LOR || op == MPI.LXOR)
            return new Datatype[] {MPI.BOOLEAN};

        if(op == MPI.BAND || op == MPI.BOR || op == MPI.BXOR)
            return INTEGERS;

        if(op == MPI.MAXLOC || op == MPI.MINLOC)
            return PAIRS;

        return NUMBERS;
    }

    private static boolean contains(Datatype[] types, Datatype type)
    {
        for(Datatype t : types)
            if(t == type)
                return true;

        return false;
    }

    /** An array of the type of {@code type} with these values (a boolean is true for any value but 0). */
    private static Object array(Datatype type, int... values)
    {
        Object array;

        if(type == MPI.BYTE)
            array = new byte[values.length];
        else if(type == MPI.CHAR)
            array = new char[values.length];
        else if(type == MPI.SHORT || type == MPI.SHORT2)
            array = new short[values.length];
        else if(type == MPI.BOOLEAN)
            array = new boolean[values.length];
        else if(type == MPI.INT || type == MPI.INT2)
            array = new int[values.length];
        else if(type == MPI.LONG || type == MPI.LONG2)
            array = new long[values.length];
        else if(type == MPI.FLOAT || type == MPI.FLOAT2)
            array = new float[values.length];
        else
            array = new double[values.length];

        for(int i = 0; i < values.length; i++)
            set(array, i, values[i]);

        return array;
    }

    private static void set(Object array, int i, long value)
    {
        if(array instanceof byte[])
            ((byte[]) array)[i] = (byte) value;
        else if(array instanceof char[])
            ((char[]) array)[i] = (char) value;
        else if(array instanceof short[])
            ((short[]) array)[i] = (short) value;
        else if(array instanceof boolean[])
            ((boolean[]) array)[i] = value != 0;
        else if(array instanceof int[])
            ((int[]) array)[i] = (int) value;
        else if(array instanceof long[])
            ((long[]) array)[i] = value;
        else if(array instanceof float[])
            ((float[]) array)[i] = value;
        else
            ((double[]) array)[i] = value;
    }

    /** The values of an array as numbers (a boolean is 0 or 1), to compare and to show. */
    private static List<Double> values(Object array)
    {
        List<Double> values = new ArrayList<>();

        for(int i = 0; i < Array.getLength(array); i++)
        {
            Object item = Array.get(array, i);

            values.add(item instanceof Boolean ? ((Boolean) item ? 1.0 : 0.0) : item instanceof Character ? (double) (Character) item : ((Number) item).doubleValue());
        }

        return values;
    }

    private static void assertValues(Object expected, Object actual, String what)
    {
        assertEquals(values(expected), values(actual), what);
    }

    /**
     * Applies {@code op} to {@code count} items of {@code in} from {@code inoffset} (guarded on both sides) and of {@code inout} from {@code inoutoffset}, and checks that the
     * items of {@code inout} are {@code expected} and that what is around them has not changed.
     */
    private static void check(Op op, String name, Datatype type, int[] in, int[] inout, int[] expected, int inoffset, int inoutoffset)
    {
        int unit = contains(PAIRS, type) ? 2 : 1;
        int count = in.length / unit;
        int[] inbuf = guarded(in, inoffset, 6), inoutbuf = guarded(inout, inoutoffset, 5), expectedbuf = guarded(expected, inoutoffset, 5);
        Object inArray = array(type, inbuf), inoutArray = array(type, inoutbuf), inCopy = array(type, inbuf);

        op.perform(inArray, inoffset, inoutArray, inoutoffset, count, type);

        assertValues(array(type, expectedbuf), inoutArray, name + " on " + type.Get_name() + ": the items of the output buffer and what is around them");
        assertValues(inCopy, inArray, name + " on " + type.Get_name() + ": the input buffer must not change");
    }

    /**
     * With different offsets and with the same one in the two buffers, because the operations have a loop for each case, and with the two operands the other way round: all the
     * operations are commutative, and an item that is left out is only seen if the operation changes it.
     */
    private static void check(Op op, String name, Datatype type, int[] in, int[] inout, int[] expected)
    {
        for(int inoffset : new int[] {3, 2})
        {
            check(op, name + " with offsets " + inoffset + " and 2", type, in, inout, expected, inoffset, 2);
            check(op, name + " with offsets " + inoffset + " and 2, the other way round", type, inout, in, expected, inoffset, 2);
        }
    }

    private static int[] guarded(int[] items, int offset, int after)
    {
        int[] buffer = new int[offset + items.length + after];

        java.util.Arrays.fill(buffer, GUARD);
        System.arraycopy(items, 0, buffer, offset, items.length);

        return buffer;
    }

    @Test
    void theNumericOperationsFoldItemByItem()
    {
        int[] in = {3, 9, 4, 5}, inout = {7, 2, 4, 6};
        Object[][] cases = {{MPI.MAX, "MAX", new int[] {7, 9, 4, 6}}, {MPI.MIN, "MIN", new int[] {3, 2, 4, 5}}, {MPI.SUM, "SUM", new int[] {10, 11, 8, 11}},
                {MPI.PROD, "PROD", new int[] {21, 18, 16, 30}}};

        for(Object[] c : cases)
            for(Datatype type : NUMBERS)
                check((Op) c[0], (String) c[1], type, in, inout, (int[]) c[2]);
    }

    @Test
    void theBitwiseOperationsWorkOnTheBitsOfEveryIntegerType()
    {
        int[] in = {0b1100, 0b1010, 0xF}, inout = {0b1010, 0b0110, 0};
        Object[][] cases = {{MPI.BAND, "BAND", new int[] {0b1000, 0b0010, 0}}, {MPI.BOR, "BOR", new int[] {0b1110, 0b1110, 0xF}},
                {MPI.BXOR, "BXOR", new int[] {0b0110, 0b1100, 0xF}}};

        for(Object[] c : cases)
            for(Datatype type : INTEGERS)
                check((Op) c[0], (String) c[1], type, in, inout, (int[]) c[2]);
    }

    @Test
    void theLogicalOperationsWorkOnBooleans()
    {
        int[] in = {1, 1, 0, 0}, inout = {0, 1, 0, 1};

        check(MPI.LAND, "LAND", MPI.BOOLEAN, in, inout, new int[] {0, 1, 0, 0});
        check(MPI.LOR, "LOR", MPI.BOOLEAN, in, inout, new int[] {1, 1, 0, 1});
        check(MPI.LXOR, "LXOR", MPI.BOOLEAN, in, inout, new int[] {1, 0, 0, 1});
    }

    /** Each pair is (value, location); the location of the maximum (minimum) that comes first wins a tie, in whichever buffer it is. */
    @Test
    void maxlocAndMinlocGiveTheLocationOfTheExtremeAndTheLowestLocationOnTies()
    {
        int[] in = {5, 1, 2, 0, 6, 2, 6, 1}, inout = {3, 0, 4, 3, 6, 1, 6, 2};

        for(Datatype type : PAIRS)
        {
            check(MPI.MAXLOC, "MAXLOC", type, in, inout, new int[] {5, 1, 4, 3, 6, 1, 6, 1});
            check(MPI.MINLOC, "MINLOC", type, in, inout, new int[] {3, 0, 2, 0, 6, 1, 6, 1});
        }
    }

    @Test
    void aByteIsSignedAndACharIsNot()
    {
        byte[] in = {-1}, inout = {1};

        MPI.MAX.perform(in, 0, inout, 0, 1, MPI.BYTE);
        assertEquals(1, inout[0], "MAX of -1 and 1 in bytes");

        in[0] = -1;
        inout[0] = 1;
        MPI.MIN.perform(in, 0, inout, 0, 1, MPI.BYTE);
        assertEquals(-1, inout[0], "MIN of -1 and 1 in bytes");

        char[] cin = {'￿'}, cinout = {1};

        MPI.MAX.perform(cin, 0, cinout, 0, 1, MPI.CHAR);
        assertEquals('￿', cinout[0], "MAX of 65535 and 1 in chars");
    }

    @Test
    void anIntegerSumWrapsAroundAndAProductOfFloatsIsExact()
    {
        int[] in = {Integer.MAX_VALUE}, inout = {1};

        MPI.SUM.perform(in, 0, inout, 0, 1, MPI.INT);
        assertEquals(Integer.MIN_VALUE, inout[0], "an int sum that overflows");

        double[] din = {0.5, -2.0}, dinout = {4.0, 1.5};

        MPI.PROD.perform(din, 0, dinout, 0, 2, MPI.DOUBLE);
        assertArrayEquals(new double[] {2.0, -3.0}, dinout, "a product of doubles");
    }

    @Test
    void zeroItemsChangeNothing()
    {
        for(int k = 0; k < PREDEFINED.length; k++)
        {
            Datatype type = accepted(PREDEFINED[k])[0];
            Object in = array(type, 1, 2), inout = array(type, 5, 6);

            PREDEFINED[k].perform(in, 0, inout, 0, 0, type);
            assertValues(array(type, 5, 6), inout, NAMES[k] + " with count 0");
        }
    }

    @Test
    void everyOperationRefusesTheTypesThatItDoesNotAccept()
    {
        Datatype[] all = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.BOOLEAN, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE, MPI.OBJECT, MPI.PACKED, MPI.SHORT2, MPI.INT2, MPI.LONG2, MPI.FLOAT2,
                MPI.DOUBLE2};

        for(int k = 0; k < PREDEFINED.length; k++)
            for(Datatype type : all)
            {
                if(contains(accepted(PREDEFINED[k]), type))
                    continue;

                int index = k;

                MPIException e = assertThrows(MPIException.class, () -> PREDEFINED[index].perform(new int[4], 0, new int[4], 0, 1, type), NAMES[k] + " on " + type.Get_name());
                assertTrue(e.getMessage().contains("MPI." + NAMES[k]) && e.getMessage().contains("cannot be applied"), "the message of " + NAMES[k] + " on " + type.Get_name() + ": " + e.getMessage());
            }

        assertTrue(SIMPLE.length + PAIRS.length + 2 == all.length, "the table of types is complete");
    }

    @Test
    void aTypeThatIsNotPredefinedIsUnknownToThePredefinedOperations()
    {
        for(int k = 0; k < PREDEFINED.length; k++)
        {
            int index = k;
            Datatype contiguous = new Contiguous(2, MPI.INT);

            MPIException e = assertThrows(MPIException.class, () -> PREDEFINED[index].perform(new int[4], 0, new int[4], 0, 1, contiguous), NAMES[k]);
            assertTrue(e.getMessage().contains("unknown"), NAMES[k] + ": " + e.getMessage());
        }
    }

    @Test
    void thePredefinedOperationsAreCommutativeAndAreSingletons()
    {
        for(int k = 0; k < PREDEFINED.length; k++)
            assertTrue(PREDEFINED[k].commutes(), NAMES[k] + " is commutative");

        assertSame(MPI.SUM, MPI.SUM);
        assertFalse(MPI.SUM == MPI.PROD);
    }

    @Test
    void aUserOperationIsCalledWithTheArgumentsOfPerformAndKeepsItsCommutativity()
    {
        List<Object> calls = new ArrayList<>();
        User_function function = new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype)
            {
                calls.add(invec);
                calls.add(inoffset);
                calls.add(inoutvec);
                calls.add(inoutoffset);
                calls.add(count);
                calls.add(datatype);
            }
        };
        int[] in = new int[3], inout = new int[3];

        Op commutative = new Op(function, true), notCommutative = new Op(function, false);

        assertTrue(commutative.commutes());
        assertFalse(notCommutative.commutes());

        notCommutative.perform(in, 1, inout, 2, 3, MPI.INT);
        assertEquals(List.of(in, 1, inout, 2, 3, MPI.INT), calls);
    }
}
