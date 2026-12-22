package es.udc.gac.fastmpj.xxdev.mpidev;

import es.udc.gac.fastmpj.xxdev.XxDevException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contexts of mpidev are communicators of the MPI that are created with MPI_Comm_create_group, which takes the number of the context as its tag,
 * and a tag that is above MPI_TAG_UB is an error (MPI_ERR_TAG). It is 2147483647 in Open MPI with its default PML (ob1) and 8388607 with UCX, which is
 * the PML that Open MPI chooses on an InfiniBand network, and the standard guarantees only 32767.
 */
class MPITagsTest
{
    private static final int[] TAG_UPPER_BOUNDS = {Integer.MAX_VALUE, 8388607, 1048575, 32767};

    @Test
    void theContextOfTheSizesIsHalfOfTheTagsThatTheMpiAcceptsRoundedDownToAPowerOfTwo()
    {
        assertEquals(1 << 30, MPITags.auxContext(Integer.MAX_VALUE), "Open MPI with ob1: as it was always");
        assertEquals(1 << 22, MPITags.auxContext(8388607), "Open MPI with UCX");
        assertEquals(1 << 19, MPITags.auxContext(1048575));
        assertEquals(1 << 14, MPITags.auxContext(32767), "the least that the standard guarantees");
    }

    @Test
    void theContextOfTheSizesIsAlwaysAnAcceptedTagForTheContextsThatFitBelowIt()
    {
        for(int upperBound : TAG_UPPER_BOUNDS)
        {
            int aux = MPITags.auxContext(upperBound);
            int last = aux - 1;

            assertTrue((long) last + aux <= upperBound, "the context " + last + " and the one of its sizes are tags below " + upperBound);
            assertDoesNotThrow(() -> MPITags.requireRoom(last, aux, upperBound));
        }
    }

    @Test
    void aContextThatDoesNotFitSaysWhyInsteadOfFailingInTheMpi()
    {
        int aux = MPITags.auxContext(8388607);
        XxDevException e = assertThrows(XxDevException.class, () -> MPITags.requireRoom(aux, aux, 8388607));

        assertTrue(e.getMessage().contains("MPI_TAG_UB"), e.getMessage());
        assertTrue(e.getMessage().contains("8388607"), e.getMessage());
    }
}
