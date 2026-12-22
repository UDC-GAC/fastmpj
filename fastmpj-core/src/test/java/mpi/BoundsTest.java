package mpi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bounds of a type from its three sets of displacements (mpiJava 1.2 3.12): the markers win over the displacements, and the sets of a replication are shifted by the positions. */
class BoundsTest
{
    private static Bounds.Range range(long min, long max)
    {
        return Bounds.Range.of(min, max);
    }

    @Test
    void withoutMarkersTheBoundsAreTheLeastAndOneMoreThanTheGreatestDisplacement()
    {
        Bounds bounds = new Bounds(range(2, 6), Bounds.Range.EMPTY, Bounds.Range.EMPTY);

        assertEquals(2, bounds.lower());
        assertEquals(7, bounds.upper());
        assertFalse(bounds.hasMarkers());
    }

    @Test
    void theMarkersWinEvenWhenTheDisplacementsAreOutsideThem()
    {
        Bounds bounds = new Bounds(range(0, 9), range(3, 5), range(1, 4));

        assertEquals(3, bounds.lower());
        assertEquals(4, bounds.upper());
        assertTrue(bounds.hasMarkers());
    }

    @Test
    void aMarkerOfOneBoundDoesNotMoveTheOtherButItsDisplacementsCountForIt()
    {
        // The pseudo-displacements are in AllDisps: the upper bound is one more than the greatest of every displacement, the marker of the lower bound included
        Bounds lowerOnly = new Bounds(range(0, 1), range(-2, 5), Bounds.Range.EMPTY);

        assertEquals(-2, lowerOnly.lower());
        assertEquals(6, lowerOnly.upper());

        Bounds upperOnly = new Bounds(range(0, 1), Bounds.Range.EMPTY, range(-3, 7));

        assertEquals(-3, upperOnly.lower());
        assertEquals(7, upperOnly.upper());
    }

    @Test
    void theBoundsOfAnEmptyTypeAreZero()
    {
        assertEquals(0, Bounds.NOTHING.lower());
        assertEquals(0, Bounds.NOTHING.upper());
    }

    @Test
    void theMarkersAreOnePseudoDisplacementAtZero()
    {
        assertEquals(0, Bounds.lbMarker().lower());
        assertEquals(1, Bounds.lbMarker().upper());
        assertEquals(0, Bounds.ubMarker().lower());
        assertEquals(0, Bounds.ubMarker().upper());
        assertEquals(0, Bounds.basic().lower());
        assertEquals(1, Bounds.basic().upper());
    }

    @Test
    void aReplicationShiftsEverySetAndAnEmptySetStaysEmpty()
    {
        Bounds spread = new Bounds(range(0, 1), range(-1, -1), Bounds.Range.EMPTY).spread(0, 10);

        assertEquals(0, spread.proper.min);
        assertEquals(11, spread.proper.max);
        assertEquals(-1, spread.lb.min);
        assertEquals(9, spread.lb.max);
        assertTrue(spread.ub.empty);
    }

    @Test
    void theUnionTakesTheLeastAndTheGreatestOfEachSet()
    {
        Bounds both = new Bounds(range(0, 1), Bounds.Range.EMPTY, range(5, 5)).union(new Bounds(range(-4, 0), range(2, 2), range(9, 9)));

        assertEquals(-4, both.proper.min);
        assertEquals(1, both.proper.max);
        assertEquals(2, both.lb.min);
        assertEquals(5, both.ub.min);
        assertEquals(9, both.ub.max);
        assertEquals(2, both.lower());
        assertEquals(9, both.upper());
    }

    @Test
    void aBlockOfElementsHasTheDisplacementsFromZero()
    {
        assertEquals(0, Bounds.block(4).lower());
        assertEquals(4, Bounds.block(4).upper());
        assertEquals(0, Bounds.block(0).upper());
    }
}
