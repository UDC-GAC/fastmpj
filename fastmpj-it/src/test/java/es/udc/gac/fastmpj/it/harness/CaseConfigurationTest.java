package es.udc.gac.fastmpj.it.harness;

import java.util.Map;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The lines of conf/collectives.properties that force an algorithm. The library refuses a key that the operation does not have, so
 * the operations whose algorithm does not depend on the size of a message must not get the cells of the table that are for it.
 */
class CaseConfigurationTest
{
    private static Map<String, String> configuration(String operation, int algorithm)
    {
        return new MpiPrograms.Case(Object.class, 4, MpiProgram.Device.NIODEV, operation, algorithm).configuration();
    }

    @Test
    void anOperationThatDependsOnTheSizeGetsTheFourCells()
    {
        assertEquals(Map.of("bcast11", "3", "bcast12", "3", "bcast21", "3", "bcast22", "3"), configuration("bcast", 3));
        assertEquals(Map.of("reducescatter11", "112", "reducescatter12", "112", "reducescatter21", "112", "reducescatter22", "112"),
                configuration("reducescatter", 112));
    }

    @Test
    void barrierAndAlltoallvOnlyGetTheCellsOfTheNumberOfProcesses()
    {
        assertEquals(Map.of("barrier11", "131", "barrier12", "131"), configuration("barrier", 131));
        assertEquals(Map.of("alltoallv11", "80", "alltoallv12", "80"), configuration("alltoallv", 80));
    }

    @Test
    void withoutAnOperationThereIsNothingToWrite()
    {
        assertEquals(Map.of(), configuration(null, 0));
    }
}
