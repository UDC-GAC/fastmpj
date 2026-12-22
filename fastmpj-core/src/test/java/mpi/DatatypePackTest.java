package mpi;

import java.lang.reflect.Array;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The packed form of the basic datatypes and of {@code Contiguous} ({@code Datatype.pack/unpack}, what {@code Comm.Pack/Unpack} and the devices rely on): the items are written one after the other in
 * big-endian order whatever the platform (so that a packed buffer means the same in every process of a job), {@code pack} gives the number of bytes that it wrote and {@code unpack} the number that
 * it read, and a buffer that is too short, an array of another type or a range outside of the array is an {@link MPIException}, not a corrupted buffer.
 */
class DatatypePackTest
{
    /** A basic type, an array of 4 items of it with extreme values, and the bytes that each item has to be. */
    private abstract static class Basic
    {
        final Datatype type;
        final int bytes;

        Basic(Datatype type, int bytes)
        {
            this.type = type;
            this.bytes = bytes;
        }

        abstract Object items();

        abstract void put(ByteBuffer buffer, Object items, int i);

        Object blank(int n)
        {
            return Array.newInstance(items().getClass().getComponentType(), n);
        }

        byte[] expected(Object items, int from, int count)
        {
            ByteBuffer buffer = ByteBuffer.allocate(count * bytes);

            for(int i = from; i < from + count; i++)
                put(buffer, items, i);

            return buffer.array();
        }

        @Override
        public String toString()
        {
            return type.Get_name();
        }
    }

    private static final Basic[] BASICS = {
            new Basic(MPI.BYTE, 1)
            {
                Object items()
                {
                    return new byte[] {Byte.MIN_VALUE, -1, 0, Byte.MAX_VALUE};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.put(((byte[]) items)[i]);
                }
            },
            new Basic(MPI.CHAR, 2)
            {
                Object items()
                {
                    return new char[] {0, 'A', 'ሴ', '￿'};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putChar(((char[]) items)[i]);
                }
            },
            new Basic(MPI.SHORT, 2)
            {
                Object items()
                {
                    return new short[] {Short.MIN_VALUE, -1, 0x0102, Short.MAX_VALUE};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putShort(((short[]) items)[i]);
                }
            },
            new Basic(MPI.BOOLEAN, 1)
            {
                Object items()
                {
                    return new boolean[] {true, false, false, true};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.put((byte) (((boolean[]) items)[i] ? 1 : 0));
                }
            },
            new Basic(MPI.INT, 4)
            {
                Object items()
                {
                    return new int[] {Integer.MIN_VALUE, -1, 0x01020304, Integer.MAX_VALUE};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putInt(((int[]) items)[i]);
                }
            },
            new Basic(MPI.LONG, 8)
            {
                Object items()
                {
                    return new long[] {Long.MIN_VALUE, -1, 0x0102030405060708L, Long.MAX_VALUE};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putLong(((long[]) items)[i]);
                }
            },
            new Basic(MPI.FLOAT, 4)
            {
                Object items()
                {
                    return new float[] {1.5f, -0.0f, Float.MAX_VALUE, Float.NEGATIVE_INFINITY};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putFloat(((float[]) items)[i]);
                }
            },
            new Basic(MPI.DOUBLE, 8)
            {
                Object items()
                {
                    return new double[] {Math.PI, -0.0, Double.MAX_VALUE, Double.POSITIVE_INFINITY};
                }

                void put(ByteBuffer b, Object items, int i)
                {
                    b.putDouble(((double[]) items)[i]);
                }
            }};

    private static final int GUARD = 0x5A;

    private static byte[] guarded(int length)
    {
        byte[] buffer = new byte[length];

        Arrays.fill(buffer, (byte) GUARD);

        return buffer;
    }

    private static void assertItems(Object expected, Object actual, String what)
    {
        assertEquals(expected.getClass(), actual.getClass(), what);

        for(int i = 0; i < Array.getLength(expected); i++)
            assertEquals(Array.get(expected, i), Array.get(actual, i), what + ", item " + i);
    }

    @Test
    void everyTypeIsWrittenInBigEndianOrderFromThePositionAndOnlyThere()
    {
        for(Basic basic : BASICS)
        {
            Object items = basic.items();
            byte[] out = guarded(40);
            int written = basic.type.pack(items, 1, 2, out, 3);
            byte[] expected = basic.expected(items, 1, 2);

            assertEquals(2 * basic.bytes, written, basic + ": bytes written");
            assertArrayEquals(expected, Arrays.copyOfRange(out, 3, 3 + written), basic + ": the packed bytes");

            for(int i = 0; i < out.length; i++)
                if(i < 3 || i >= 3 + written)
                    assertEquals(GUARD, out[i], basic + ": byte " + i + " is outside of what was packed");
        }
    }

    @Test
    void whatIsPackedIsUnpackedAtAnotherOffset()
    {
        for(Basic basic : BASICS)
        {
            Object items = basic.items();
            byte[] packed = guarded(basic.bytes * 4 + 5);
            int written = basic.type.pack(items, 0, 4, packed, 5);
            Object got = basic.blank(7);
            int read = basic.type.unpack(packed, 5, got, 2, 4);

            assertEquals(written, read, basic + ": bytes read are the bytes written");
            assertEquals(4 * basic.bytes, read, basic + ": bytes read");

            for(int i = 0; i < 4; i++)
                assertEquals(Array.get(items, i), Array.get(got, 2 + i), basic + ": item " + i);

            Object zero = basic.blank(1);

            for(int i : new int[] {0, 1, 6})
                assertEquals(Array.get(zero, 0), Array.get(got, i), basic + ": item " + i + " is outside of what was unpacked");
        }
    }

    @Test
    void packingZeroItemsWritesNothing()
    {
        for(Basic basic : BASICS)
        {
            byte[] out = guarded(4);

            assertEquals(0, basic.type.pack(basic.items(), 0, 0, out, 2), basic.toString());
            assertArrayEquals(guarded(4), out, basic.toString());
            assertEquals(0, basic.type.unpack(out, 2, basic.blank(1), 0, 0), basic.toString());
        }
    }

    @Test
    void theSizeInBytesAndThePackedSizeAreThoseOfTheJavaPrimitive()
    {
        for(Basic basic : BASICS)
        {
            assertEquals(basic.bytes, basic.type.getSizeInBytes(), basic + ": size in bytes");
            assertEquals(5 * basic.bytes, basic.type.packedSize(5), basic + ": packed size of 5");
            assertEquals(1, basic.type.Size(), basic + ": Size() counts items, and a basic type is one");
        }
    }

    @Test
    void aContiguousTypeIsPackedAsItsBaseTypeIsTimesTheNumberOfItems()
    {
        for(Basic basic : BASICS)
        {
            Datatype triple = new Contiguous(3, basic.type);
            Object items = basic.blank(6);

            System.arraycopy(basic.items(), 0, items, 0, 4);
            System.arraycopy(basic.items(), 0, items, 4, 2);

            byte[] viaContiguous = guarded(6 * basic.bytes), viaBase = guarded(6 * basic.bytes);
            int written = triple.pack(items, 0, 2, viaContiguous, 0);

            assertEquals(6 * basic.bytes, written, basic + ": bytes written for 2 x contiguous(3)");
            assertEquals(basic.type.pack(items, 0, 6, viaBase, 0), written, basic.toString());
            assertArrayEquals(viaBase, viaContiguous, basic + ": same bytes as 6 items of the base type");
            assertEquals(6 * basic.bytes, triple.packedSize(2), basic + ": packed size of 2 x contiguous(3)");
            assertEquals(3 * basic.bytes, triple.getSizeInBytes(), basic + ": size in bytes of contiguous(3)");

            Object got = basic.blank(6);

            assertEquals(written, triple.unpack(viaContiguous, 0, got, 0, 2), basic.toString());
            assertItems(items, got, basic + ": unpacked through the contiguous type");
        }
    }

    @Test
    void anArrayOfAnotherTypeOrNotAnArrayOrOutOfRangeIsAnError()
    {
        for(Basic basic : BASICS)
        {
            Object wrong = basic.type == MPI.INT ? new long[8] : new int[8];

            assertTrue(assertThrows(MPIException.class, () -> basic.type.pack(wrong, 0, 1, new byte[64], 0), basic + ": array of another type").getMessage().contains("packing"));
            assertTrue(assertThrows(MPIException.class, () -> basic.type.unpack(new byte[64], 0, wrong, 0, 1), basic + ": array of another type").getMessage().contains("unpacking"));
            assertTrue(assertThrows(MPIException.class, () -> basic.type.pack("not an array", 0, 1, new byte[64], 0), basic.toString()).getMessage().contains("not an array"));
            assertTrue(assertThrows(MPIException.class, () -> basic.type.unpack(new byte[64], 0, "not an array", 0, 1), basic.toString()).getMessage().contains("not an array"));

            assertThrows(MPIException.class, () -> basic.type.pack(basic.items(), 2, 3, new byte[64], 0), basic + ": 3 items from 2 in an array of 4");
            assertThrows(MPIException.class, () -> basic.type.unpack(new byte[64], 0, basic.blank(4), 2, 3), basic + ": 3 items from 2 in an array of 4");
        }
    }

    @Test
    void aBufferThatIsTooShortIsAnErrorAndIsNotWrittenOrRead()
    {
        for(Basic basic : BASICS)
        {
            byte[] out = guarded(4 * basic.bytes + 2);

            assertTrue(assertThrows(MPIException.class, () -> basic.type.pack(basic.items(), 0, 4, out, 3), basic + ": 4 items at position 3 of " + out.length + " bytes").getMessage().contains("Out of bounds"));
            assertArrayEquals(guarded(out.length), out, basic + ": a failed pack must not write");

            byte[] in = new byte[4 * basic.bytes + 2];
            Object got = basic.blank(4);

            assertThrows(MPIException.class, () -> basic.type.unpack(in, 3, got, 0, 4), basic + ": 4 items in the " + (in.length - 3) + " bytes from position 3");
            assertThrows(MPIException.class, () -> basic.type.unpack(in, 0, got, 0, 5), basic + ": 5 items in " + in.length + " bytes");
        }
    }

    @Test
    void packedIsATypeOfBytes() throws MPIException
    {
        // mpiJava 1.2 3.2: the elements of MPI.PACKED are Java bytes, and Pack_size refuses only MPI.OBJECT (3.13)
        byte[] in = {1, 2, 3, 4, 5}, out = new byte[8], back = new byte[5];

        assertEquals(MPI.BYTE.packedSize(5), MPI.PACKED.packedSize(5));
        assertEquals(byte[].class, MPI.PACKED.createArray(3).getClass());
        assertEquals(4, MPI.PACKED.pack(in, 1, 4, out, 0));
        assertEquals(4, MPI.PACKED.unpack(out, 0, back, 0, 4));
        assertArrayEquals(new byte[] {2, 3, 4, 5, 0}, back);
    }

    @Test
    void theTypesThatMarkBoundsHaveNoItemsToPack()
    {

        for(Datatype marker : new Datatype[] {MPI.LB, MPI.UB})
        {
            assertThrows(MPIException.class, () -> marker.pack(new byte[4], 0, 1, new byte[4], 0), marker.Get_name());
            assertThrows(MPIException.class, () -> marker.unpack(new byte[4], 0, new byte[4], 0, 1), marker.Get_name());
            assertThrows(MPIException.class, () -> marker.packedSize(1), marker.Get_name());
        }
    }
}
