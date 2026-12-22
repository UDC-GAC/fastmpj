package mpi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * What a status says about the message that it describes (MPI-1.3 3.2.5 and 3.12.5; mpiJava 1.2 3.2): {@code Get_count} is the number of items of the type that the message has, or
 * {@code UNDEFINED} if it is not a whole number of them, and {@code Get_elements} the number of basic elements, which is defined even when the last item is incomplete.
 * A message of objects counts objects, in both.
 */
class StatusTest
{
    @Test
    void theCountOfABasicTypeIsTheBytesOverTheSizeOfTheItem()
    {
        Status status = new Status(1, 2, 12);

        assertEquals(3, status.Get_count(MPI.INT));
        assertEquals(12, status.Get_count(MPI.BYTE));
        assertEquals(6, status.Get_count(MPI.SHORT));
        assertEquals(MPI.UNDEFINED, status.Get_count(MPI.DOUBLE), "12 bytes are not a whole number of doubles");
        assertEquals(MPI.UNDEFINED, status.Get_count(MPI.LONG2), "12 bytes are not a whole number of pairs of longs");
    }

    @Test
    void anIncompleteItemMakesTheCountUndefinedButNotTheElements()
    {
        Datatype triple = Datatype.Contiguous(3, MPI.INT);
        Status whole = new Status(0, 0, 24), partial = new Status(0, 0, 20), odd = new Status(0, 0, 10);

        assertEquals(2, whole.Get_count(triple));
        assertEquals(6, whole.Get_elements(triple));
        assertEquals(MPI.UNDEFINED, partial.Get_count(triple));
        assertEquals(5, partial.Get_elements(triple));
        assertEquals(MPI.UNDEFINED, odd.Get_count(MPI.INT));
        assertEquals(MPI.UNDEFINED, odd.Get_elements(MPI.INT), "10 bytes do not make a whole number of ints");
    }

    @Test
    void aPairIsTwoElements()
    {
        Status status = new Status(0, 0, 16);

        assertEquals(2, status.Get_count(MPI.INT2));
        assertEquals(4, status.Get_elements(MPI.INT2));
        assertEquals(1, status.Get_count(MPI.DOUBLE2));
        assertEquals(2, status.Get_elements(MPI.DOUBLE2));
    }

    @Test
    void aMessageOfObjectsCountsObjectsWhateverTheBytes()
    {
        Status status = new Status(0, 0, 4096, 6);
        Datatype pair = Datatype.Contiguous(2, MPI.OBJECT), triple = Datatype.Contiguous(3, MPI.OBJECT), four = Datatype.Contiguous(4, MPI.OBJECT);

        assertEquals(6, status.Get_count(MPI.OBJECT));
        assertEquals(6, status.Get_elements(MPI.OBJECT));
        assertEquals(3, status.Get_count(pair));
        assertEquals(2, status.Get_count(triple));
        assertEquals(MPI.UNDEFINED, status.Get_count(four));
        assertEquals(6, status.Get_elements(four));
    }

    @Test
    void aTypeWithoutSizeHasNoItems()
    {
        assertEquals(0, new Status(0, 0, 8).Get_count(Datatype.Contiguous(0, MPI.INT)));
        assertEquals(0, new Status(0, 0, 8).Get_elements(Datatype.Contiguous(0, MPI.INT)));
    }

    @Test
    void anEmptyStatusIsFromNoOneWithNothing()
    {
        Status status = new Status();

        assertEquals(MPI.ANY_SOURCE, status.source);
        assertEquals(MPI.ANY_TAG, status.tag);
        assertEquals(MPI.UNDEFINED, status.index);
        assertEquals(0, status.Get_count(MPI.INT));
        assertEquals(0, status.Get_count(MPI.OBJECT));
        assertEquals(0, status.Get_elements(MPI.INT));
    }

    @Test
    void theStatusOfTheNullProcessIsEmptyAndFromTheNullProcess()
    {
        Status status = Status.nullProcess();

        assertEquals(MPI.PROC_NULL, status.source);
        assertEquals(MPI.ANY_TAG, status.tag);
        assertEquals(0, status.Get_count(MPI.INT));
        assertEquals(0, status.Get_count(MPI.OBJECT));
    }

    @Test
    void theFieldsAreTheOnesThatWereGiven()
    {
        Status status = new Status(3, 7, 8, 2);

        assertEquals(3, status.source);
        assertEquals(7, status.tag);
        assertEquals(0, status.index);
        assertEquals(2, status.numObj);
        assertFalse(status.Test_cancelled());
    }
}
