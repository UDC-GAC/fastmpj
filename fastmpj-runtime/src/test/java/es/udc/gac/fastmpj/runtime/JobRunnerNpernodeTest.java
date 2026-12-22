package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What {@code -npernode} means: at most that many processes on a node, and never more than its slots, as {@code mpirun --map-by ppr:N:node} does. */
class JobRunnerNpernodeTest
{
    private static List<FMPJMachine> machines(int... slots)
    {
        List<FMPJMachine> machines = new ArrayList<>();

        for(int i = 0; i < slots.length; i++)
            machines.add(new FMPJMachine("n" + (i + 1), slots[i]));

        return machines;
    }

    private static List<Integer> slotsOf(List<FMPJMachine> machines)
    {
        List<Integer> slots = new ArrayList<>();

        for(FMPJMachine machine : machines)
            slots.add(machine.getSlots());

        return slots;
    }

    // ---- the processes of a node: -npernode capped by the slots

    @Test
    void aNodeRunsNoMoreProcessesThanItsSlots()
    {
        List<FMPJMachine> machines = machines(4, 4, 4, 4);

        // measured with Open MPI 5 in a 4 nodes x 4 slots allocation: --map-by ppr:8:node -np 8 gives 4 + 4
        assertEquals(16, JobRunner.capacity(machines, 8));
        assertEquals(List.of(4, 4, 4, 4), slotsOf(machines));
    }

    @Test
    void aNodeRunsNoMoreProcessesThanNpernode()
    {
        List<FMPJMachine> machines = machines(4, 4, 4, 4);

        assertEquals(8, JobRunner.capacity(machines, 2));
        assertEquals(List.of(2, 2, 2, 2), slotsOf(machines));
    }

    @Test
    void theNodesWithFewerSlotsKeepThemAndTheCapacityAddsThemUp()
    {
        List<FMPJMachine> machines = machines(4, 4, 2);

        assertEquals(8, JobRunner.capacity(machines, 3));
        assertEquals(List.of(3, 3, 2), slotsOf(machines));
    }

    // ---- the processes of the job when -np is not given

    @Test
    void withoutNpTheJobIsAsBigAsTheCapacityOfTheNodesUnderAScheduler()
    {
        // SLURM_NTASKS was 16 and the user said -npernode 2 on 4 nodes: 8 processes, not 16 and an error
        assertEquals(8, JobRunner.defaultProcesses(true, false, 2, machines(2, 2, 2, 2), 16));
    }

    @Test
    void withoutNpernodeUnderASchedulerTheJobIsTheTasksOfTheJob()
    {
        assertEquals(16, JobRunner.defaultProcesses(true, false, 0, machines(4, 4, 4, 4), 16));
    }

    @Test
    void withoutNpTheJobIsAsBigAsTheCapacityOfTheNodesOfAHostfile()
    {
        assertEquals(8, JobRunner.defaultProcesses(false, false, 2, machines(2, 2, 2, 2), 0));
        assertEquals(7, JobRunner.defaultProcesses(false, false, 3, machines(3, 3, 1), 0));
    }

    @Test
    void withoutNpernodeAHostfileGivesOneProcessPerNode()
    {
        assertEquals(3, JobRunner.defaultProcesses(false, false, 0, machines(3, 3, 1), 0));
    }

    @Test
    void smdevUnderASchedulerTakesTheSlotsOfTheFirstNode()
    {
        assertEquals(4, JobRunner.defaultProcesses(true, true, 2, machines(4, 4), 8));
    }

    // ---- fewer processes than the capacity is fine, more is not

    @Test
    void fewerProcessesThanTheCapacityAreAccepted()
    {
        // fmpjrun -np 2 -npernode 1 inside an allocation of 4 nodes, -np 6 -npernode 4 on 2 nodes... used to be "too many nodes"
        assertDoesNotThrow(() -> JobRunner.requireCapacity(4, 4, 2, 1));
        assertDoesNotThrow(() -> JobRunner.requireCapacity(4, 16, 6, 4));
        assertDoesNotThrow(() -> JobRunner.requireCapacity(4, 16, 16, 4));
    }

    @Test
    void moreProcessesThanTheCapacityAreRejectedAndTheMessageSaysWhy()
    {
        String message = assertThrows(FMPJRuntimeException.class, () -> JobRunner.requireCapacity(4, 8, 12, 2)).getMessage();

        assertTrue(message.contains("not enough") && message.contains("12") && message.contains("8") && message.contains("2 process-per-node") && message.contains("slots"), message);
    }

    // ---- a job that runs on this machine alone has no nodes to apply it to

    private static String stderrOf(boolean local, int npernode)
    {
        ByteArrayOutputStream captured = new ByteArrayOutputStream();

        JobRunner.warnIfNpernodeIsIgnored(local, npernode, new PrintStream(captured, true, StandardCharsets.UTF_8));

        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void npernodeInAJobOnThisMachineAloneIsIgnoredAndTheUserIsTold()
    {
        String notice = stderrOf(true, 2);

        assertTrue(notice.contains("-npernode") && notice.contains("ignored") && notice.contains("this machine"), notice);
    }

    @Test
    void nothingIsSaidWithoutNpernodeOrOnSeveralMachines()
    {
        assertEquals("", stderrOf(true, 0));
        assertEquals("", stderrOf(false, 2));
    }
}
