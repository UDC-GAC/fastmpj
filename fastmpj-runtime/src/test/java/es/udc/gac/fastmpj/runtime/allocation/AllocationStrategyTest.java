package es.udc.gac.fastmpj.runtime.allocation;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AllocationStrategyTest
{
    private static final FMPJAllocationStrategy FILL_UP = new FMPJAllocationFillupStrategy();
    private static final FMPJAllocationStrategy ROUND_ROBIN = new FMPJAllocationRoundRobinStrategy();

    private static List<FMPJMachine> machines(int slots, String... names)
    {
        return Arrays.stream(names).map(name -> new FMPJMachine(name, slots)).collect(Collectors.toList());
    }

    @Test
    void fillUpFillsEachMachineBeforeMovingToTheNext()
    {
        Allocation allocation = FILL_UP.allocate(3, machines(2, "a", "b"));

        assertEquals(List.of("a", "a", "b"), allocation.hosts());
        assertArrayEquals(new int[] {0, 1}, allocation.nodes().get(0).ranks());
        assertArrayEquals(new int[] {2}, allocation.nodes().get(1).ranks());
    }

    @Test
    void fillUpOversubscribesOneProcessAtATimeWhenTheSlotsAreUsedUp()
    {
        Allocation allocation = FILL_UP.allocate(5, machines(2, "a", "b"));

        assertEquals(List.of("a", "a", "b", "b", "a"), allocation.hosts());
        assertArrayEquals(new int[] {0, 1, 4}, allocation.nodes().get(0).ranks());
        assertArrayEquals(new int[] {2, 3}, allocation.nodes().get(1).ranks());
    }

    @Test
    void fillUpPutsEveryProcessOnTheFirstMachineIfItHasRoom()
    {
        Allocation allocation = FILL_UP.allocate(3, machines(8, "a", "b"));

        assertEquals(List.of("a", "a", "a"), allocation.hosts());
        assertEquals(0, allocation.nodes().get(1).nprocs());
    }

    @Test
    void roundRobinDealsTheProcessesOutCyclically()
    {
        Allocation allocation = ROUND_ROBIN.allocate(3, machines(2, "a", "b"));

        assertEquals(List.of("a", "b", "a"), allocation.hosts());
        assertArrayEquals(new int[] {0, 2}, allocation.nodes().get(0).ranks());
        assertArrayEquals(new int[] {1}, allocation.nodes().get(1).ranks());
    }

    @Test
    void roundRobinIgnoresTheSlots()
    {
        Allocation allocation = ROUND_ROBIN.allocate(4, machines(1, "a", "b"));

        assertEquals(List.of("a", "b", "a", "b"), allocation.hosts());
    }

    @Test
    void aStrategyKeepsNothingFromAPreviousAllocation()
    {
        FILL_UP.allocate(4, machines(2, "a", "b"));
        ROUND_ROBIN.allocate(4, machines(2, "a", "b"));

        assertEquals(List.of("c", "c"), FILL_UP.allocate(2, machines(2, "c", "d")).hosts());
        assertEquals(List.of("c", "d"), ROUND_ROBIN.allocate(2, machines(2, "c", "d")).hosts());
    }

    @Test
    void allocatingTwiceTheSameGivesTheSameAllocation()
    {
        List<FMPJMachine> machines = machines(2, "a", "b", "c");

        assertEquals(FILL_UP.allocate(5, machines).hosts(), FILL_UP.allocate(5, machines).hosts());
        assertEquals(ROUND_ROBIN.allocate(5, machines).hosts(), ROUND_ROBIN.allocate(5, machines).hosts());
    }

    @Test
    void theMachinesAreNotChangedByAnAllocation()
    {
        List<FMPJMachine> machines = machines(2, "a", "b");

        FILL_UP.allocate(3, machines);

        assertEquals(2, machines.size());
        assertEquals(2, machines.get(0).getSlots());
        assertEquals("a", machines.get(0).getName());
    }

    @Test
    void everyMachineIsInTheAllocationAndOnlySomeAreUsed()
    {
        Allocation allocation = FILL_UP.allocate(2, machines(2, "a", "b", "c"));

        assertEquals(List.of("a", "b", "c"), allocation.nodes().stream().map(Allocation.Node::name).collect(Collectors.toList()));
        assertEquals(List.of("a"), allocation.usedNodes().stream().map(Allocation.Node::name).collect(Collectors.toList()));
        assertEquals(2, allocation.nprocs());
    }

    @Test
    void anAllocationOverTheFirstMachineOnlyIsWhatASingleJvmRuns()
    {
        // With smdev all the ranks run in the first machine
        List<FMPJMachine> machines = machines(1, "a", "b");

        Allocation allocation = ROUND_ROBIN.allocate(3, machines.subList(0, 1));

        assertEquals(List.of("a", "a", "a"), allocation.hosts());
        assertEquals(1, allocation.nodes().size());
    }

    @Test
    void theRanksOfANodeAreACopy()
    {
        Allocation allocation = FILL_UP.allocate(2, machines(2, "a"));

        allocation.nodes().get(0).ranks()[0] = 99;

        assertArrayEquals(new int[] {0, 1}, allocation.nodes().get(0).ranks());
    }

    @Test
    void theAllocationCannotBeChanged()
    {
        Allocation allocation = FILL_UP.allocate(2, machines(2, "a"));

        assertThrows(UnsupportedOperationException.class, () -> allocation.hosts().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> allocation.nodes().clear());
    }

    @Test
    void aNodeIsDescribedWithItsRanks()
    {
        Allocation allocation = FILL_UP.allocate(2, machines(4, "a"));

        assertEquals("Hostname: a\tNum Slots: 4\n\tNum Procs: 2\n\tRanks: [0, 1]", allocation.nodes().get(0).toString());
    }
}
