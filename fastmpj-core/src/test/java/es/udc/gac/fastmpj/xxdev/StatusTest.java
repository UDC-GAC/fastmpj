package es.udc.gac.fastmpj.xxdev;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The status that a device gives: who sent the message, its tag, its size in bytes and, for objects, how many there are. */
class StatusTest
{
    @Test
    void theFieldsAreTheOnesThatWereGiven()
    {
        Status status = new Status(2, 7, 100, 5);

        assertEquals(2, status.getRank());
        assertEquals(7, status.getTag());
        assertEquals(100, status.getBytes());
        assertEquals(5, status.getNumObj());
    }

    @Test
    void withoutAnObjectCountItIsZero()
    {
        assertEquals(0, new Status(2, 7, 100, 0).getNumObj());
    }

    @Test
    void theObjectCountCanBeSet()
    {
        Status status = new Status(2, 7, 100, 0);

        status.setNumObj(9);
        assertEquals(9, status.getNumObj());
    }
}
