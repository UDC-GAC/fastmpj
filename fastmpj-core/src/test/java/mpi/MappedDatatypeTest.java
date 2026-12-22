package mpi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The derived types that are not a block of elements (mpiJava 1.2 3.12: the sequence of the displacements of the elements, in units of the index of the array; the size is its length
 * and the bounds are its least displacement and one more than its greatest). The messages of the types are checked, on the model of the specification, by the programs of
 * {@code dtypes}; here the parts that a message does not show: which types are sent in place, and the copies of the elements from and to the array.
 */
class MappedDatatypeTest
{
    private static int[] counting(int n)
    {
        int[] a = new int[n];

        for(int i = 0; i < n; i++)
            a[i] = i;

        return a;
    }

    /** Pairs of ints with a gap: the displacements 0, 1, 3 and 4 of each item, 5 apart. */
    private static Datatype gaps() throws MPIException
    {
        return Datatype.Vector(2, 2, 3, MPI.INT);
    }

    @Test
    void aTypeThatIsABlockOfElementsIsSentInPlace() throws MPIException
    {
        assertTrue(Datatype.Vector(3, 2, 2, MPI.INT).isDense());
        assertTrue(Datatype.Vector(2, 1, 1, MPI.INT).isDense());
        assertTrue(Datatype.Hvector(2, 3, 3, MPI.INT).isDense());
        assertTrue(Datatype.Indexed(new int[] {2, 1}, new int[] {0, 2}, MPI.INT).isDense());
        assertTrue(Datatype.Hindexed(new int[] {1, 2}, new int[] {0, 1}, MPI.DOUBLE).isDense());
        assertTrue(Datatype.Vector(0, 2, 2, MPI.INT).isDense());
    }

    @Test
    void aTypeWithGapsOrAnotherOrderIsNotSentInPlace() throws MPIException
    {
        assertFalse(gaps().isDense());
        assertFalse(Datatype.Hvector(2, 3, 5, MPI.INT).isDense());
        assertFalse(Datatype.Indexed(new int[] {1, 1}, new int[] {1, 0}, MPI.INT).isDense());
        assertFalse(Datatype.Indexed(new int[] {1}, new int[] {1}, MPI.INT).isDense());
        assertFalse(Datatype.Indexed(new int[] {1}, new int[] {-1}, MPI.INT).isDense());
        assertFalse(Datatype.Contiguous(2, gaps()).isDense());
        assertFalse(Datatype.Vector(2, 1, 2, Datatype.Contiguous(2, MPI.INT)).isDense());
        assertTrue(Datatype.Contiguous(3, Datatype.Vector(2, 1, 1, MPI.INT)).isDense());
    }

    @Test
    void theSizeTheBoundsAndTheExtentComeFromTheDisplacements() throws MPIException
    {
        Datatype type = gaps();

        assertEquals(4, type.Size());
        assertEquals(0, type.Lb());
        assertEquals(5, type.Ub());
        assertEquals(5, type.Extent());
        assertEquals(16, type.getSizeInBytes());
        assertEquals(32, Datatype.Vector(2, 2, 3, MPI.DOUBLE).getSizeInBytes());

        // A negative stride puts the second block before the first
        Datatype backwards = Datatype.Vector(2, 1, -2, MPI.INT);

        assertEquals(2, backwards.Size());
        assertEquals(-2, backwards.Lb());
        assertEquals(1, backwards.Ub());
        assertEquals(3, backwards.Extent());

        // The extent of the old type is what spaces the copies: a vector of vectors, and copies of a type that has gaps
        Datatype spaced = Datatype.Vector(2, 1, 3, MPI.INT);
        Datatype copies = Datatype.Contiguous(2, spaced);

        assertEquals(4, spaced.Extent());
        assertEquals(4, copies.Size());
        assertEquals(0, copies.Lb());
        assertEquals(8, copies.Ub());
        assertEquals(8, copies.Extent());
    }

    @Test
    void anEmptyTypeHasNothing() throws MPIException
    {
        assertEquals(0, Datatype.Vector(2, 0, 3, MPI.INT).Size());
        assertEquals(0, Datatype.Indexed(new int[0], new int[0], MPI.INT).Size());
        assertEquals(0, Datatype.Indexed(new int[] {0, 0}, new int[] {4, 7}, MPI.INT).Size());
    }

    @Test
    void theBasicTypeOfTheElementsIsTheOneOfTheOldTypeWhateverTheDepth() throws MPIException
    {
        Datatype quad = Datatype.Contiguous(2, Datatype.Contiguous(2, MPI.INT));

        assertSame(MPI.INT, Datatype.Vector(2, 1, 2, quad).getElementType());
        assertSame(MPI.INT, quad.getElementType());
        assertSame(MPI.OBJECT, Datatype.Hvector(2, 1, 5, MPI.OBJECT).getElementType());
    }

    @Test
    void anArrayForSeveralItemsHasTheElementsOfAllOfThem() throws MPIException
    {
        Object array = gaps().createArray(3);

        assertEquals(12, ((int[]) array).length);
        assertEquals(0, ((Object[]) Datatype.Hvector(2, 3, 5, MPI.OBJECT).createArray(0)).length);
    }

    @Test
    void gatherTakesTheElementsOfEachItemInTheOrderOfTheDisplacements() throws MPIException
    {
        int[] taken = new int[8];

        gaps().gather(counting(12), 1, 2, taken, 0);
        assertArrayEquals(new int[] {1, 2, 4, 5, 6, 7, 9, 10}, taken);

        // The order is the one of the type, not the one of the array
        int[] reordered = new int[4];

        Datatype.Indexed(new int[] {2, 2}, new int[] {5, 0}, MPI.INT).gather(counting(8), 0, 1, reordered, 0);
        assertArrayEquals(new int[] {5, 6, 0, 1}, reordered);
    }

    @Test
    void scatterPutsTheElementsWhereTheItemsGoAndLeavesTheRest() throws MPIException
    {
        int[] elements = {1, 2, 3, 4, 5, 6, 7, 8};
        int[] array = new int[12];

        java.util.Arrays.fill(array, -1);
        gaps().scatter(elements, 8, array, 1, 2);
        assertArrayEquals(new int[] {-1, 1, 2, -1, 3, 4, 5, 6, -1, 7, 8, -1}, array);
    }

    @Test
    void scatterOfAnIncompleteItemFillsItsFirstDisplacements() throws MPIException
    {
        int[] elements = {1, 2, 3, 4, 5, 6, 7, 8};

        for(int received = 0; received <= 8; received++)
        {
            int[] array = new int[12];
            int[] expected = new int[12];
            int[] at = {1, 2, 4, 5, 6, 7, 9, 10};

            java.util.Arrays.fill(array, -1);
            java.util.Arrays.fill(expected, -1);

            for(int e = 0; e < received; e++)
                expected[at[e]] = e + 1;

            gaps().scatter(elements, received, array, 1, 2);
            assertArrayEquals(expected, array, "elements received: " + received);
        }
    }

    @Test
    void theItemsMustFitInTheArray() throws MPIException
    {
        Datatype type = gaps();

        // One item reaches the displacement 4 and the second one, 5 further, the displacement 9
        type.checkBounds(new int[5], 0, 1);
        type.checkBounds(new int[10], 0, 2);
        type.checkBounds(new int[11], 1, 2);
        type.checkBounds(new int[0], 0, 0);
        assertThrows(MPIException.class, () -> type.checkBounds(new int[4], 0, 1));
        assertThrows(MPIException.class, () -> type.checkBounds(new int[9], 0, 2));
        assertThrows(MPIException.class, () -> type.checkBounds(new int[10], 1, 2));
        assertThrows(MPIException.class, () -> type.checkBounds(new int[10], -1, 1));
        assertThrows(MPIException.class, () -> type.checkBounds("not an array", 0, 1));

        // The first displacement can be before the offset
        Datatype before = Datatype.Indexed(new int[] {1}, new int[] {-2}, MPI.INT);

        before.checkBounds(new int[3], 2, 1);
        assertThrows(MPIException.class, () -> before.checkBounds(new int[3], 1, 1));
    }

    @Test
    void theArgumentsAreChecked()
    {
        assertThrows(MPIException.class, () -> Datatype.Vector(-1, 1, 1, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Vector(1, -1, 1, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hvector(-1, 1, 1, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hvector(1, -1, 1, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Indexed(new int[] {1, 2}, new int[] {0}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Indexed(new int[] {1}, new int[] {0, 1}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Indexed(new int[] {-1}, new int[] {0}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hindexed(new int[] {1, 2}, new int[] {0}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hindexed(new int[] {1}, new int[] {0, 1}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hindexed(new int[] {-1}, new int[] {0}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Indexed(null, new int[] {0}, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Hindexed(new int[] {1}, null, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Vector(1, 1, 1, null));
        assertThrows(MPIException.class, () -> Datatype.Indexed(new int[] {1}, new int[] {0}, null));
    }

    @Test
    void theMarkersOfTheBoundsHaveNoElementsButMoveTheBounds() throws MPIException
    {
        // MPI.LB is one pseudo-displacement 0 of the lower bound, so its bounds are 0 and 1
        Datatype lower = Datatype.Vector(2, 1, 2, MPI.LB), upper = Datatype.Hindexed(new int[] {1}, new int[] {4}, MPI.UB);

        assertEquals(0, lower.Size());
        assertEquals(0, lower.Lb());
        assertEquals(3, lower.Ub());
        assertEquals(0, upper.Size());
        // With no marker of the lower bound it is the least of every displacement, the pseudo-displacement 4 of the upper bound included
        assertEquals(4, upper.Lb());
        assertEquals(4, upper.Ub());
        assertEquals(0, Datatype.Contiguous(3, MPI.LB).Size());
        assertEquals(3, Datatype.Contiguous(3, MPI.LB).Extent());
    }

    @Test
    void aStructHasTheBlocksOneAfterTheOtherAndTheMarkersOnlyMoveTheBounds() throws MPIException
    {
        Datatype type = Datatype.Struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Datatype[] {MPI.LB, MPI.INT, MPI.UB});

        assertEquals(2, type.Size());
        assertEquals(-1, type.Lb());
        assertEquals(4, type.Ub());
        assertEquals(5, type.Extent());
        assertFalse(type.isDense());

        // Copies of it are one extent (5) apart, not one size (2)
        int[] taken = new int[4];

        Datatype.Contiguous(2, type).gather(counting(8), 0, 1, taken, 0);
        assertArrayEquals(new int[] {0, 1, 5, 6}, taken);
    }

    @Test
    void aStructTakesTheBlocksInTheOrderOfTheArraysWhateverTheirDisplacements() throws MPIException
    {
        Datatype type = Datatype.Struct(new int[] {2, 1}, new int[] {5, 0}, new Datatype[] {MPI.INT, MPI.INT});
        int[] taken = new int[3];

        type.gather(counting(8), 0, 1, taken, 0);
        assertArrayEquals(new int[] {5, 6, 0}, taken);
        assertEquals(0, type.Lb());
        assertEquals(7, type.Ub());
    }

    @Test
    void aStructOfBlocksThatMakeAnArrayWithNoMarkerIsABlockOfElements() throws MPIException
    {
        assertTrue(Datatype.Struct(new int[] {2, 1}, new int[] {0, 2}, new Datatype[] {MPI.INT, MPI.INT}).isDense());
        assertTrue(Datatype.Struct(new int[0], new int[0], new Datatype[0]).isDense());
        assertFalse(Datatype.Struct(new int[] {1, 1, 1}, new int[] {0, 0, 1}, new Datatype[] {MPI.LB, MPI.INT, MPI.UB}).isDense());
    }

    @Test
    void aStructHasTheBaseTypeOfItsBlocksAndTheMarkersHaveNone() throws MPIException
    {
        assertSame(MPI.DOUBLE, Datatype.Struct(new int[] {1, 1}, new int[] {0, 2}, new Datatype[] {MPI.LB, MPI.DOUBLE}).getElementType());
        assertSame(MPI.LB, Datatype.Struct(new int[] {1, 1}, new int[] {0, 3}, new Datatype[] {MPI.LB, MPI.UB}).getElementType());
        assertSame(MPI.INT, Datatype.Struct(new int[] {1, 1}, new int[] {0, 4}, new Datatype[] {Datatype.Vector(2, 1, 2, MPI.INT), MPI.INT}).getElementType());
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 4}, new Datatype[] {MPI.INT, MPI.LONG}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 4}, new Datatype[] {Datatype.Vector(2, 1, 2, MPI.INT), MPI.DOUBLE}));
    }

    @Test
    void aStructThatIsBuiltWithBadArgumentsIsAnError()
    {
        assertThrows(MPIException.class, () -> Datatype.Struct(null, new int[] {0}, new Datatype[] {MPI.INT}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1}, null, new Datatype[] {MPI.INT}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1}, new int[] {0}, null));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1, 1}, new int[] {0}, new Datatype[] {MPI.INT, MPI.INT}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 1}, new Datatype[] {MPI.INT}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 1}, new Datatype[] {MPI.INT, null}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {-1}, new int[] {0}, new Datatype[] {MPI.INT}));
        assertThrows(MPIException.class, () -> Datatype.Struct(new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE}, new int[] {0, 0}, new Datatype[] {MPI.INT, MPI.INT}));
    }

    @Test
    void tooManyElementsAreAnErrorNotAnOverflow()
    {
        assertThrows(MPIException.class, () -> Datatype.Vector(Integer.MAX_VALUE, 2, 1, MPI.INT));
        assertThrows(MPIException.class, () -> Datatype.Indexed(new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE}, new int[] {0, 0}, MPI.INT));
    }

    /** The bytes of the elements in the order of the message, as packing them as basic elements gives them. */
    private static byte[] packed(int... elements) throws MPIException
    {
        byte[] bytes = new byte[4 * elements.length];

        assertEquals(bytes.length, MPI.INT.pack(elements, 0, elements.length, bytes, 0));

        return bytes;
    }

    @Test
    void packTakesTheElementsOfEachItemAsTheMessageDoes() throws MPIException
    {
        byte[] out = new byte[40];

        assertEquals(32, gaps().pack(counting(12), 1, 2, out, 4));
        assertArrayEquals(java.util.Arrays.copyOfRange(packed(1, 2, 4, 5, 6, 7, 9, 10), 0, 32), java.util.Arrays.copyOfRange(out, 4, 36));
        assertArrayEquals(new byte[4], java.util.Arrays.copyOfRange(out, 0, 4));
        assertArrayEquals(new byte[4], java.util.Arrays.copyOfRange(out, 36, 40));
        assertEquals(0, gaps().pack(counting(12), 1, 0, out, 0));
    }

    @Test
    void unpackPutsTheElementsWhereTheItemsGoAndLeavesTheRest() throws MPIException
    {
        byte[] in = new byte[4 + 32];

        System.arraycopy(packed(1, 2, 3, 4, 5, 6, 7, 8), 0, in, 4, 32);

        int[] array = new int[12];

        java.util.Arrays.fill(array, -1);
        assertEquals(32, gaps().unpack(in, 4, array, 1, 2));
        assertArrayEquals(new int[] {-1, 1, 2, -1, 3, 4, 5, 6, -1, 7, 8, -1}, array);
    }

    @Test
    void packAndUnpackOfTheSameTypeGiveTheElementsBack() throws MPIException
    {
        Datatype type = Datatype.Indexed(new int[] {2, 1}, new int[] {5, 0}, MPI.INT);
        int[] source = counting(10), out = new int[10];
        byte[] bytes = new byte[100];

        assertEquals(12, type.pack(source, 1, 1, bytes, 0));
        assertEquals(12, type.unpack(bytes, 0, out, 1, 1));
        assertArrayEquals(new int[] {0, 1, 0, 0, 0, 0, 6, 7, 0, 0}, out);
    }

    @Test
    void packOfItemsThatDoNotFitTheArrayOrTheOutputIsAnErrorAndWritesNothing() throws MPIException
    {
        byte[] out = new byte[100];

        assertThrows(MPIException.class, () -> gaps().pack(counting(9), 0, 2, out, 0));
        assertThrows(MPIException.class, () -> gaps().pack(counting(12), 0, 2, new byte[31], 0));
        assertThrows(MPIException.class, () -> gaps().pack(counting(12), 0, 2, new byte[40], 9));
        assertArrayEquals(new byte[100], out);
    }

    @Test
    void unpackOfTooFewBytesOrOfItemsThatDoNotFitTheArrayIsAnErrorAndWritesNothing() throws MPIException
    {
        int[] array = new int[12];
        byte[] in = new byte[40];

        java.util.Arrays.fill(array, -1);
        assertThrows(MPIException.class, () -> gaps().unpack(in, 9, array, 0, 2));
        assertThrows(MPIException.class, () -> gaps().unpack(new byte[31], 0, array, 0, 2));
        assertThrows(MPIException.class, () -> gaps().unpack(in, 0, new int[9], 0, 2));
        assertThrows(MPIException.class, () -> gaps().unpack(in, 0, array, 5, 2));

        int[] untouched = new int[12];

        java.util.Arrays.fill(untouched, -1);
        assertArrayEquals(untouched, array);
    }

    @Test
    void objectsAreMovedToo() throws MPIException
    {
        Datatype type = Datatype.Vector(2, 1, 2, MPI.OBJECT);
        Object[] source = {"a", "b", "c", "d"}, out = new Object[4];
        byte[] bytes = new byte[1000];
        int end = type.pack(source, 0, 1, bytes, 0);

        assertEquals(end, type.unpack(bytes, 0, out, 0, 1));
        assertArrayEquals(new Object[] {"a", null, "c", null}, out);
    }

    @Test
    void scatterCanTakeTheElementsFromAnyPlaceOfTheArrayOfTheMessage() throws MPIException
    {
        int[] elements = {9, 9, 1, 2, 3, 4, 9};
        int[] array = new int[6];

        // The blocks of the collectives are received one after another in a temporary array and each one is put from where it starts
        gaps().scatter(elements, 2, 4, array, 0, 1);
        assertArrayEquals(new int[] {1, 2, 0, 3, 4, 0}, array);
    }
}
