package es.udc.gac.fastmpj.it.mpi.dtypes;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The model of the datatypes, against displacement sequences that were worked out by hand from the formulas of mpiJava 1.2 (3.12): the programs of
 * the derived types that FastMPJ does not have yet cannot show that the model is right, so this does.
 */
class ModelTest
{
    private static void is(Model model, int lb, int ub, int... disps)
    {
        assertArrayEquals(disps, model.disps);
        assertEquals(lb, model.lb(), "lb");
        assertEquals(ub, model.ub(), "ub");
        assertEquals(ub - lb, model.extent(), "extent");
        assertEquals(disps.length, model.size(), "size");
    }

    @Test
    void aBasicTypeIsOneElementAtZero()
    {
        is(Model.basic(), 0, 1, 0);
    }

    @Test
    void contiguousPutsCopiesOneExtentApart()
    {
        is(Model.contiguous(3, Model.basic()), 0, 3, 0, 1, 2);
        is(Model.contiguous(2, Model.contiguous(3, Model.basic())), 0, 6, 0, 1, 2, 3, 4, 5);
    }

    @Test
    void vectorStridesAreInExtentsOfTheOldType()
    {
        is(Model.vector(2, 3, 4, Model.basic()), 0, 7, 0, 1, 2, 4, 5, 6);
        is(Model.vector(3, 1, -2, Model.basic()), -4, 1, 0, -2, -4);

        // A pair has extent 2: the blocks of 1 pair start 3 pairs (6 indexes) apart
        is(Model.vector(2, 1, 3, Model.contiguous(2, Model.basic())), 0, 8, 0, 1, 6, 7);
    }

    @Test
    void hvectorStridesAreIndexesOfTheBuffer()
    {
        is(Model.hvector(2, 3, 7, Model.contiguous(2, Model.basic())), 0, 13, 0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12);
        is(Model.hvector(3, 1, -3, Model.basic()), -6, 1, 0, -3, -6);
    }

    @Test
    void indexedDisplacementsAreInExtentsAndHindexedInIndexes()
    {
        is(Model.indexed(new int[] {2, 1, 3}, new int[] {0, 4, 7}, Model.basic()), 0, 10, 0, 1, 4, 7, 8, 9);
        is(Model.indexed(new int[] {1, 2}, new int[] {1, 3}, Model.contiguous(2, Model.basic())), 2, 10, 2, 3, 6, 7, 8, 9);
        is(Model.hindexed(new int[] {2, 1, 3}, new int[] {0, 5, 9}, Model.basic()), 0, 12, 0, 1, 5, 9, 10, 11);
        is(Model.hindexed(new int[] {1, 0, 2}, new int[] {9, 3, 5}, Model.basic()), 5, 10, 9, 5, 6);
    }

    @Test
    void aStructTakesEachBlockWithTheExtentOfItsOwnType()
    {
        Model pair = Model.contiguous(2, Model.basic());

        is(Model.struct(new int[] {2, 3}, new int[] {0, 6}, new Model[] {pair, Model.basic()}), 0, 9, 0, 1, 2, 3, 6, 7, 8);
    }

    @Test
    void theMarkersMoveTheBoundsAndHaveNoElements()
    {
        // LB at -1, two elements at 0, UB at 4: the extent is 5 and the elements are 0 and 1
        is(Model.struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Model[] {Model.lbMarker(), Model.basic(), Model.ubMarker()}), -1, 4, 0, 1);

        // Only a UB: the lower bound is the least displacement and the upper bound is that of the marker
        is(Model.struct(new int[] {1, 1}, new int[] {0, 3}, new Model[] {Model.basic(), Model.ubMarker()}), 0, 3, 0);

        // Only an LB: the upper bound is one past the greatest displacement of the elements and the marker
        is(Model.struct(new int[] {1, 2}, new int[] {-2, 0}, new Model[] {Model.lbMarker(), Model.basic()}), -2, 2, 0, 1);
    }
}
