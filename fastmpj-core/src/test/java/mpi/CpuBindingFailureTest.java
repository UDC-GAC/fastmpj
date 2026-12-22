package mpi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A rank that was asked to bind to a core and cannot does not run unbound: MPI.Init fails. Only showing the binding is information, so it is only a
 * warning. No test needs hwloc: without the library of jhwloc the binding fails to load, and with it the topology file does not exist.
 */
class CpuBindingFailureTest
{
    @AfterEach
    void restore()
    {
        System.clearProperty("cpu.bind");
        System.clearProperty("hwloc.topology");
    }

    @Test
    void bindingByCoreWithoutATopologyFileFails()
    {
        System.setProperty("cpu.bind", "core:0");

        MPIException error = assertThrows(MPIException.class, () -> MPIUtil.CPUBinding(null));

        assertTrue(error.getMessage().contains("CPU binding"), error.getMessage());
    }

    @Test
    void bindingByCoreThatCannotBeDoneFails()
    {
        System.setProperty("cpu.bind", "core:0:true");
        System.setProperty("hwloc.topology", "/nonexistent/topology.xml");

        assertThrows(MPIException.class, () -> MPIUtil.CPUBinding(null));
    }

    @Test
    void showingTheBindingThatCannotBeReadIsNotAnError()
    {
        System.setProperty("cpu.bind", "none:true");
        System.setProperty("hwloc.topology", "/nonexistent/topology.xml");

        assertDoesNotThrow(() -> MPIUtil.CPUBinding(null));
    }
}
