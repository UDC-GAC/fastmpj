package es.udc.gac.fastmpj.xxdev;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A process id is its rank: two ids of the same rank are the same process, also as the key of a hash table. */
class ProcessIDTest
{
    @Test
    void idsOfTheSameRankAreEqualAndOthersAreNot()
    {
        ProcessID three = new ProcessID(3);

        assertEquals(three, three);
        assertEquals(new ProcessID(3), three);
        assertEquals(three, new ProcessID(3));
        assertNotEquals(new ProcessID(4), three);
        assertNotEquals(null, three);
        assertNotEquals(Integer.valueOf(3), three);
        assertNotEquals("3", three);
    }

    @Test
    void equalIdsHaveTheSameHashCodeSoTheyFindEachOtherInAHashTable()
    {
        assertEquals(new ProcessID(3).hashCode(), new ProcessID(3).hashCode());

        Map<ProcessID, String> names = new HashMap<>();

        names.put(new ProcessID(3), "three");
        assertEquals("three", names.get(new ProcessID(3)));

        Set<ProcessID> set = new HashSet<>();

        set.add(new ProcessID(1));
        set.add(new ProcessID(1));
        set.add(new ProcessID(2));
        assertEquals(2, set.size());
        assertTrue(set.contains(new ProcessID(2)));
        assertFalse(set.contains(new ProcessID(5)));
    }

    @Test
    void theRankCanBeReadAndChangedAndShowsAsText()
    {
        ProcessID id = new ProcessID(3);

        assertEquals(3, id.getRank());
        assertEquals("3", id.toString());

        id.setRank(9);
        assertEquals(9, id.getRank());
        assertEquals(new ProcessID(9), id);
        assertEquals("9", id.toString());
    }
}
