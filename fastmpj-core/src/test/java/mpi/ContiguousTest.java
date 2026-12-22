package mpi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code Datatype.Contiguous} (MPI-1.3 3.12.1; mpiJava 1.2 3.12: sizes, extents and bounds are counted in items of the array): {@code count} copies of the old type one extent apart.
 * The size and the extent are the count times those of the old type, and the bounds are the old ones extended by the copies. The bounds of the displacement sequences of
 * every type and count are checked, on the model of the specification, by the program {@code dtypes/ContiguousBounds}.
 */
class ContiguousTest
{
    @Test
    void theSizeTheExtentAndTheBoundsOfSeveralCopiesOfABasicType()
    {
        Datatype type = Datatype.Contiguous(3, MPI.INT);

        assertEquals(3, type.Size());
        assertEquals(3, type.Extent());
        assertEquals(0, type.Lb());
        assertEquals(3, type.Ub());
        assertEquals(12, type.getSizeInBytes());
    }

    @Test
    void copiesOfCopiesMultiply()
    {
        Datatype type = Datatype.Contiguous(2, Datatype.Contiguous(3, MPI.DOUBLE));

        assertEquals(6, type.Size());
        assertEquals(6, type.Extent());
        assertEquals(0, type.Lb());
        assertEquals(6, type.Ub());
        assertEquals(48, type.getSizeInBytes());
    }

    @Test
    void zeroCopiesAreAnEmptyType()
    {
        Datatype type = Datatype.Contiguous(0, MPI.INT);

        assertEquals(0, type.Size());
        assertEquals(0, type.Extent());
        assertEquals(0, type.getSizeInBytes());
        assertEquals(0, ((int[]) type.createArray(5)).length);
        assertEquals(0, type.packedSize(5));
    }

    @Test
    void aNegativeCountIsAnError()
    {
        assertThrows(MPIException.class, () -> Datatype.Contiguous(-1, MPI.INT));
    }

    @Test
    void anArrayForSeveralItemsHasTheItemsOfAllTheCopies()
    {
        Datatype pair = Datatype.Contiguous(2, MPI.INT);

        assertEquals(10, ((int[]) pair.createArray(5)).length);
        assertEquals(int.class, pair.getDatatypeClass());
        assertEquals(14, ((double[]) Datatype.Contiguous(7, MPI.DOUBLE).createArray(2)).length);
    }

    @Test
    void theMarkerOfTheLowerBoundHasNoSizeAndKeepsItsPositionWhenCopied()
    {
        Datatype type = Datatype.Contiguous(3, MPI.LB);

        // The pseudo-displacements of the lower bound are 0, 1 and 2, so by the formulas of mpiJava 1.2 3.12 the bounds are 0 and 3
        assertEquals(0, type.Size());
        assertEquals(3, type.Extent());
        assertEquals(0, type.Lb());
        assertEquals(3, type.Ub());
    }

    @Test
    void theNamesOfThePredefinedPairsAndTheNameThatTheUserGives()
    {
        assertEquals("MPI.INT2", MPI.INT2.Get_name());
        assertEquals("MPI.DOUBLE2", MPI.DOUBLE2.Get_name());

        Datatype type = Datatype.Contiguous(2, MPI.INT);

        type.Set_name("my pair");
        assertEquals("my pair", type.Get_name());
    }
}
