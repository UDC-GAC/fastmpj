package es.udc.gac.fastmpj.runtime.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlurmAllocationTest
{
    private static List<String> range(String prefix, int from, int to)
    {
        List<String> names = new ArrayList<String>();

        for(int i=from;i<=to;i++)
            names.add(prefix+i);

        return names;
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists)
    {
        List<String> all = new ArrayList<String>();

        for(List<String> list: lists)
            all.addAll(list);

        return all;
    }

    private static List<String> describe(List<FMPJMachine> machines)
    {
        List<String> out = new ArrayList<String>();

        for(FMPJMachine machine: machines)
            out.add(machine.getName()+":"+machine.getSlots());

        return out;
    }

    private static String errorOfNodeList(String nodelist)
    {
        return assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parseNodeList(nodelist)).getMessage();
    }

    private static String errorOfTasks(String tasks)
    {
        return assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parseTasksPerNode(tasks)).getMessage();
    }

    @Test
    void aSingleHostIsAList()
    {
        assertEquals(List.of("node1"), SlurmAllocation.parseNodeList("node1"));
    }

    @Test
    void hostsWithoutBracketsAreSeparatedByCommas()
    {
        assertEquals(List.of("a", "b", "c"), SlurmAllocation.parseNodeList("a,b,c"));
    }

    @Test
    void theExampleOfTheSlurmDocumentationIsExpandedInOrder()
    {
        List<String> expected = concat(range("foo", 2, 10), List.of("foo12"), range("foo", 99, 105), List.of("bar"), range("foobar", 3, 11));

        assertEquals(expected, SlurmAllocation.parseNodeList("foo[2-10,12,99-105],bar,foobar[3-11]"));
    }

    @Test
    void aRangeKeepsTheLeadingZerosOfItsStart()
    {
        assertEquals(List.of("node08", "node09", "node10", "node11"), SlurmAllocation.parseNodeList("node[08-11]"));
        assertEquals(List.of("n001", "n002", "n003"), SlurmAllocation.parseNodeList("n[001-003]"));
    }

    @Test
    void aRangeWithoutLeadingZerosIsNotPadded()
    {
        assertEquals(List.of("n8", "n9", "n10", "n11"), SlurmAllocation.parseNodeList("n[8-11]"));
    }

    @Test
    void theNumbersOfARangeAreNotGroupedByThousands()
    {
        Locale saved = Locale.getDefault();

        try
        {
            for(Locale locale: new Locale[] { Locale.US, Locale.GERMANY, Locale.FRANCE })
            {
                Locale.setDefault(locale);
                assertEquals(List.of("node999", "node1000", "node1001"), SlurmAllocation.parseNodeList("node[999-1001]"), locale.toString());
                assertEquals(List.of("n0999", "n1000", "n1001"), SlurmAllocation.parseNodeList("n[0999-1001]"), locale.toString());
            }
        }
        finally
        {
            Locale.setDefault(saved);
        }
    }

    @Test
    void singleNumbersInBracketsAreKeptAsWritten()
    {
        assertEquals(List.of("n01", "n03", "n10"), SlurmAllocation.parseNodeList("n[01,03,10]"));
    }

    @Test
    void aRangeOfOneNumberIsThatNumber()
    {
        assertEquals(List.of("n5"), SlurmAllocation.parseNodeList("n[5-5]"));
    }

    @Test
    void aPrefixThatEndsInDigitsIsNotAnIndex()
    {
        assertEquals(List.of("node121", "node122"), SlurmAllocation.parseNodeList("node12[1-2]"));
        assertEquals(List.of("node12"), SlurmAllocation.parseNodeList("node12"));
    }

    @Test
    void textAfterTheBracketsIsPartOfTheHostName()
    {
        assertEquals(List.of("rack1-ib", "rack2-ib"), SlurmAllocation.parseNodeList("rack[1-2]-ib"));
        assertEquals(List.of("gpu-node1.cluster", "gpu-node2.cluster", "other"), SlurmAllocation.parseNodeList("gpu-node[1-2].cluster,other"));
    }

    @Test
    void severalBracketGroupsInOneNameGiveEveryCombination()
    {
        assertEquals(List.of("r1n1", "r1n2", "r2n1", "r2n2"), SlurmAllocation.parseNodeList("r[1-2]n[1-2]"));
        assertEquals(List.of("r1n1", "r1n3", "r2n1", "r2n3"), SlurmAllocation.parseNodeList("r[1-2]n[1,3]"));
    }

    @Test
    void groupsAndPlainHostsCanBeMixed()
    {
        assertEquals(List.of("a1", "a3", "b2", "c"), SlurmAllocation.parseNodeList("a[1,3],b[2],c"));
    }

    @Test
    void theEndsOfTheListAreTrimmed()
    {
        assertEquals(List.of("a", "b"), SlurmAllocation.parseNodeList(" a,b\n"));
    }

    @Test
    void anEmptyNodeListIsAnErrorThatNamesTheVariable()
    {
        for(String nodelist: new String[] { null, "", "  " })
            assertTrue(errorOfNodeList(nodelist).contains("SLURM_NODELIST"), String.valueOf(nodelist));
    }

    @Test
    void aMalformedNodeListIsAnErrorThatShowsIt()
    {
        for(String nodelist: new String[] { "n[1-2", "n1-2]", "n[]", "n[1-]", "n[-2]", "n[a-b]", "n[1,,2]", "[1-3]", "n[1-2],,m", "n[1-2],", ",n1",
                "n[[1]]", "n[1-2-3]", "n[1,]", "n[1-2,]", "n[,1]" })
        {
            String message = errorOfNodeList(nodelist);

            assertTrue(message.contains("SLURM_NODELIST"), nodelist+": "+message);
            assertTrue(message.contains(nodelist.trim()), nodelist+": "+message);
        }
    }

    @Test
    void theKindOfBracketErrorIsReported()
    {
        assertTrue(errorOfNodeList("n[[1]]").contains("nested brackets"));
        assertTrue(errorOfNodeList("n[1]]").contains("unbalanced brackets"));
        assertTrue(errorOfNodeList("n[1").contains("unbalanced brackets"));
    }

    @Test
    void aRangeWithOneInvalidEndIsReportedAsInvalid()
    {
        assertTrue(errorOfNodeList("n[1-a]").contains("invalid number or range <1-a>"));
        assertTrue(errorOfNodeList("n[a-2]").contains("invalid number or range <a-2>"));
    }

    @Test
    void aReversedRangeIsAnErrorAndNotAnEmptyList()
    {
        String message = errorOfNodeList("n[10-2]");

        assertTrue(message.contains("n[10-2]"), message);
        assertTrue(message.contains("reversed"), message);
    }

    @Test
    void aRangeBeyondTheIntegersIsAnErrorAndNotAnException()
    {
        assertTrue(errorOfNodeList("n[1-99999999999]").contains("SLURM_NODELIST"));
    }

    @Test
    void aTaskCountIsOneHost()
    {
        assertEquals(List.of(4), SlurmAllocation.parseTasksPerNode("4"));
    }

    @Test
    void theExampleOfTheSlurmDocumentationRepeatsTheTasks()
    {
        List<Integer> parsed = SlurmAllocation.parseTasksPerNode("2(x10),5,100(x16)");
        List<Integer> expected = new ArrayList<Integer>();

        for(int i=0;i<10;i++)
            expected.add(2);

        expected.add(5);

        for(int i=0;i<16;i++)
            expected.add(100);

        assertEquals(expected, parsed);
    }

    @Test
    void theEndsOfTheTaskListAreTrimmed()
    {
        assertEquals(Arrays.asList(2, 2, 1), SlurmAllocation.parseTasksPerNode(" 2(x2),1\n"));
    }

    @Test
    void repeatedAndSingleCountsKeepTheirOrder()
    {
        assertEquals(Arrays.asList(2, 2, 1), SlurmAllocation.parseTasksPerNode("2(x2),1"));
        assertEquals(Arrays.asList(1, 3, 3), SlurmAllocation.parseTasksPerNode("1,3(x2)"));
    }

    @Test
    void aMalformedTaskListIsAnErrorThatShowsIt()
    {
        for(String tasks: new String[] { null, "", "0", "-1", "2(x0)", "0(x2)", "2(x)", "2(3)", "abc", "2(x3)junk", "junk2(x3)", "2,,3", "2(x3",
                "99999999999", "2(x99999999999)", "2,", ",2" })
        {
            String message = errorOfTasks(tasks);

            assertTrue(message.contains("SLURM_TASKS_PER_NODE"), tasks+": "+message);

            if(tasks != null && !tasks.isEmpty())
                assertTrue(message.contains(tasks), tasks+": "+message);
        }
    }

    @Test
    void theNodesAndTheirTasksFormTheMachines()
    {
        assertEquals(List.of("a1:4", "a2:4"), describe(SlurmAllocation.parse("a[1-2]", "4(x2)", 2, 8)));
        assertEquals(List.of("a1:2", "a2:1", "a3:1"), describe(SlurmAllocation.parse("a[1-3]", "2,1(x2)", 3, 4)));
    }

    @Test
    void aTaskCountThatSlurmDoesNotSetIsTakenFromTheTasksPerNode()
    {
        assertEquals(List.of("a1:3", "b:3"), describe(SlurmAllocation.parse("a1,b", "3(x2)", 2, -1)));
    }

    @Test
    void aTaskCountThatIsNotPositiveAndNotMinusOneIsAnError()
    {
        for(int ntasks: new int[] { 0, -2 })
        {
            String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a", "1", 1, ntasks)).getMessage();

            assertTrue(message.contains("SLURM_NTASKS <"+ntasks+">"), message);
        }
    }

    @Test
    void aNumberOfNodesThatIsNotPositiveIsAnError()
    {
        for(int nnodes: new int[] { 0, -1 })
        {
            String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a", "1", nnodes, 1)).getMessage();

            assertTrue(message.contains("SLURM_NNODES <"+nnodes+">"), message);
        }
    }

    @Test
    void moreNodesThanNNodesIsAnErrorAndNotAnException()
    {
        String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a,b,c", "1(x2)", 2, 2)).getMessage();

        assertTrue(message.contains("SLURM_NNODES <2>"), message);
        assertTrue(message.contains("<3>"), message);
    }

    @Test
    void fewerNodesThanNNodesIsAnError()
    {
        // srun -N 30 -w odin001: the node list has one node and the tasks per node have thirty entries
        String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("odin001", "4(x30)", 30, 120)).getMessage();

        assertTrue(message.contains("SLURM_NNODES <30>"), message);
        assertTrue(message.contains("<1>"), message);
    }

    @Test
    void aNumberOfTaskEntriesDifferentFromNNodesIsAnError()
    {
        String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a,b", "4(x3)", 2, 8)).getMessage();

        assertTrue(message.contains("SLURM_NNODES <2>"), message);
        assertTrue(message.contains("SLURM_TASKS_PER_NODE"), message);
        assertTrue(message.contains("<3>"), message);
    }

    @Test
    void aTaskCountDifferentFromTheSumOfTheTasksPerNodeIsAnError()
    {
        String message = assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a,b", "4(x2)", 2, 7)).getMessage();

        assertTrue(message.contains("SLURM_NTASKS <7>"), message);
        assertTrue(message.contains("<8>"), message);
    }

    @Test
    void aMalformedListInTheAllocationIsAnError()
    {
        assertTrue(assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a[2-1]", "1", 1, 1)).getMessage().contains("SLURM_NODELIST"));
        assertTrue(assertThrows(FMPJRuntimeException.class, () -> SlurmAllocation.parse("a", "0", 1, 1)).getMessage().contains("SLURM_TASKS_PER_NODE"));
    }

    @Test
    void everyCallBuildsItsOwnMachines()
    {
        List<FMPJMachine> first = SlurmAllocation.parse("a", "1", 1, 1);
        List<FMPJMachine> second = SlurmAllocation.parse("a", "1", 1, 1);

        first.get(0).setSlots(9);

        assertEquals(1, second.get(0).getSlots());
    }
}
