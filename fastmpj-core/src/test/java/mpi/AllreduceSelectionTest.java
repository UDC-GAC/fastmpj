package mpi;

import java.util.Set;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * With the table of the jar, an {@code Allreduce} must not use an algorithm in which a process exchanges messages with all the others when there are many: neither the
 * one in which everybody sends to everybody, nor a reduce in which the root receives from everybody. The device records the messages of one process.
 */
class AllreduceSelectionTest
{
    /** The processes that rank {@code me} of {@code size} sends to, or receives from, in an Allreduce of {@code count} items. */
    private static Set<String> peers(String operation, int me, int size, int count) throws Exception
    {
        ProcessID[] pids = new ProcessID[size];

        for(int i = 0; i < size; i++)
            pids[i] = new ProcessID(i);

        RecordingDevice device = new RecordingDevice();

        new Intracomm(device, new Group(pids, me), 10).Allreduce(new float[count], 0, new float[count], 0, count, MPI.FLOAT, MPI.SUM);

        return device.events.stream().filter(e -> e.startsWith(operation + " ") || e.startsWith("i" + operation + " ")).map(e -> e.substring(e.indexOf(' ') + 1))
                .collect(Collectors.toSet());
    }

    @ParameterizedTest
    @CsvSource({"32, 1, 5", "32, 4095, 5", "32, 4096, 5", "64, 1, 6", "64, 4095, 6", "128, 1024, 7"})
    void theFirstOfManyProcessesReceivesFromTheLogarithmOfThem(int size, int count, int expected) throws Exception
    {
        assertEquals(expected, peers("recv", 0, size, count).size());
    }

    /** With a reduce and a broadcast, the last process sends its part to the root and then, at most, the result to one process of each level of the tree. */
    @ParameterizedTest
    @ValueSource(ints = {9, 12, 24, 31, 40, 48, 100})
    void withoutAPowerOfTwoTheLastProcessDoesNotSendToAllTheOthers(int size) throws Exception
    {
        int levels = Integer.SIZE - Integer.numberOfLeadingZeros(size - 1);

        for(int count : new int[] {1, 4095, 4096, 65536})
        {
            Set<String> to = peers("send", size - 1, size, count);

            assertTrue(to.contains("0") && to.size() <= 1 + levels, size + " processes, " + count + " items, it sends to " + to);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 5, 6, 7})
    void aFewProcessesThatAreNotAPowerOfTwoSendToAllTheOthers(int size) throws Exception
    {
        assertEquals(size - 1, peers("send", size - 1, size, 1024).size());
    }
}
