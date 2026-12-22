package mpi;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the collective operations are: only in {@code Intracomm} and what inherits from it, as in mpiJava 1.2 (section 4, "Intracomm.Barrier"...) and MPJ Express. MPI-1.3 5.6 does not define
 * them on an inter-communicator, so {@code Intercomm.Barrier()} has to be an error of the compiler and not one of the run time, and {@code Comm} does not have them either: a variable of the
 * type {@code Comm} cannot be used for a collective operation.
 */
class CollectiveHierarchyTest
{
    private static final Set<String> COLLECTIVES = new HashSet<>(Arrays.asList("Barrier", "Bcast", "Gather", "Gatherv", "Scatter", "Scatterv", "Allgather", "Allgatherv", "Alltoall", "Alltoallv",
            "Reduce", "Allreduce", "Reduce_scatter", "Scan"));

    /** The names of the public methods of the class (declared or inherited) that are collective operations. */
    private static Set<String> collectivesOf(Class<?> type)
    {
        Set<String> found = new TreeSet<>();

        for(Method method : type.getMethods())
            if(COLLECTIVES.contains(method.getName()))
                found.add(method.getName());

        return found;
    }

    @Test
    void intracommHasEveryCollectiveOperation()
    {
        assertEquals(new TreeSet<>(COLLECTIVES), collectivesOf(Intracomm.class));
    }

    @Test
    void theTopologiesInheritThemFromIntracomm()
    {
        assertEquals(new TreeSet<>(COLLECTIVES), collectivesOf(Cartcomm.class));
        assertEquals(new TreeSet<>(COLLECTIVES), collectivesOf(Graphcomm.class));
    }

    @Test
    void commHasNoCollectiveOperation()
    {
        assertTrue(collectivesOf(Comm.class).isEmpty(), "Comm has " + collectivesOf(Comm.class));
    }

    @Test
    void intercommHasNoCollectiveOperation()
    {
        assertTrue(collectivesOf(Intercomm.class).isEmpty(), "Intercomm has " + collectivesOf(Intercomm.class));
    }
}
