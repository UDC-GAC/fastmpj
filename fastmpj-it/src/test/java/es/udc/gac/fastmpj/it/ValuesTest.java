package es.udc.gac.fastmpj.it;

import java.lang.reflect.Array;
import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.CheckFailed;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The data that the programs send: any basic type, always the same for the same seed, different for another, and checkable by ranges. */
class ValuesTest
{
    @Test
    void everyBasicTypeIsThere()
    {
        assertEquals(9, Values.TYPES.length);
        assertEquals("INT", Values.name(MPI.INT));
        assertEquals("OBJECT", Values.name(MPI.OBJECT));
    }

    @Test
    void theValuesAreTheSameForTheSameSeedAndDifferentForAnother()
    {
        for(mpi.Datatype type : Values.TYPES)
        {
            Object a = Values.make(type, 40, 3), b = Values.make(type, 40, 3), c = Values.make(type, 40, 4);

            assertEquals(40, Array.getLength(a), Values.name(type));
            assertTrue(Arrays.deepEquals(new Object[] {a}, new Object[] {b}), Values.name(type));
            assertTrue(!Arrays.deepEquals(new Object[] {a}, new Object[] {c}), "another seed gives the same values for " + Values.name(type));
        }
    }

    @Test
    void theValuesOfOneElementDoNotRepeatInARowOfTheSameType()
    {
        for(mpi.Datatype type : Values.TYPES)
        {
            if(type == MPI.BOOLEAN || type == MPI.BYTE)
                continue;

            Object a = Values.make(type, 40, 1);

            assertNotEquals(Array.get(a, 0), Array.get(a, 1), Values.name(type));
        }
    }

    @Test
    void aBlankArrayHasTheDefaultValueOfTheType()
    {
        assertArrayEquals(new int[5], (int[]) Values.blank(MPI.INT, 5));
        assertArrayEquals(new Object[3], (Object[]) Values.blank(MPI.OBJECT, 3));
    }

    @Test
    void aRangeIsComparedWithAnotherRangeOfAnotherArray()
    {
        for(mpi.Datatype type : Values.TYPES)
        {
            Object source = Values.make(type, 20, 9);
            Object target = Values.blank(type, 30);

            System.arraycopy(source, 3, target, 8, 7);
            Values.equal(type, source, 3, target, 8, 7, "copy");
            Values.equal(type, Values.blank(type, 30), 0, target, 0, 8, "before the range");
            Values.equal(type, Values.blank(type, 30), 15, target, 15, 15, "after the range");
        }
    }

    @Test
    void aRangeThatDiffersIsAFailureThatNamesTheType()
    {
        Object source = Values.make(MPI.INT, 20, 9);
        Object target = Values.blank(MPI.INT, 20);
        CheckFailed e = assertThrows(CheckFailed.class, () -> Values.equal(MPI.INT, source, 0, target, 0, 10, "the payload"));

        assertTrue(e.getMessage().contains("the payload") && e.getMessage().contains("INT"), e.getMessage());
    }
}
