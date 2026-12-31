package mpi;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The collectives that exchange data with other processes must not use a non-blocking send next to a non-blocking receive. A device
 * that cannot hand the array of Java to its transport (the garbage collector may move it) copies the data of every non-blocking call, so
 * {@code isend} + {@code irecv} cost two copies and {@code irecv} + {@code send} only one; a blocking {@code send} is zero copy.
 * The receives are posted first, so the sends that wait for their receive (large messages) always find it posted and the processes cannot
 * deadlock, and nothing is waited for between the sends. The device records the order of the calls, and each algorithm is forced through
 * the table of {@code collectives.properties} that the library reads.
 */
class ExchangeOrderTest
{
    private static final int SIZE = 4, ME = 1;

    private static Map<String, String> table;
    private static Map<String, String> original;
    private RecordingDevice device;
    private Intracomm comm;

    // The static field is read by reflection, so the compiler cannot check the type of the map
    @SuppressWarnings("unchecked")
    @BeforeEach
    void communicatorOfFourProcesses() throws Exception
    {
        Field properties = Intracomm.class.getDeclaredField("properties");

        properties.setAccessible(true);
        table = (Map<String, String>) properties.get(null);
        original = new HashMap<>(table);

        ProcessID[] pids = new ProcessID[SIZE];

        for(int i = 0; i < SIZE; i++)
            pids[i] = new ProcessID(i);

        device = new RecordingDevice();
        comm = new Intracomm(device, new Group(pids, ME), 10);
    }

    @AfterEach
    void putTheTableBack()
    {
        table.clear();
        table.putAll(original);
    }

    private static void force(String collective, int algorithm)
    {
        for(String suffix : new String[] {"11", "12", "21", "22"})
            table.put(collective + suffix, String.valueOf(algorithm));
    }

    private static boolean isSend(String event)
    {
        return event.startsWith("send ") || event.startsWith("isend ");
    }

    /** Nothing is sent without copy-costly calls, every receive is waited for and each send finds its receive posted and still pending. */
    private void checkSchedule(boolean allReceivesBeforeTheFirstSend)
    {
        List<String> events = device.events;
        int firstSend = Integer.MAX_VALUE, lastReceive = -1;

        assertFalse(events.stream().anyMatch(e -> e.startsWith("isend")), "no non-blocking send: " + events);
        assertTrue(events.stream().anyMatch(e -> e.startsWith("send ")), "it sends: " + events);

        for(int i = 0; i < events.size(); i++)
        {
            String e = events.get(i);

            if(e.startsWith("irecv"))
            {
                lastReceive = i;
                assertTrue(events.contains("wait " + e), "the receive is waited for: " + e + " in " + events);
            }

            if(isSend(e))
            {
                String peer = e.substring(e.indexOf(' ') + 1);
                int posted = events.subList(0, i).lastIndexOf("irecv " + peer);
                int waited = events.indexOf("wait irecv " + peer);

                assertTrue(posted >= 0, "the receive from " + peer + " is posted before the send to it: " + events);
                assertTrue(waited > i, "and it is waited for after the send: " + events);
                firstSend = Math.min(firstSend, i);
            }
        }

        if(allReceivesBeforeTheFirstSend)
            assertTrue(lastReceive < firstSend, "all the receives are posted before the first send: " + events);
    }

    @Test
    void allreduceByRecursiveDoubling()
    {
        force("allreduce", Intracomm.BTe_ALLREDUCE);

        try
        {
            comm.Allreduce(new int[4], 0, new int[4], 0, 4, MPI.INT, MPI.SUM);
        }
        catch(MPIException e)
        {
            throw new AssertionError(e);
        }

        // two steps, with the partners of rank 1 (1 ^ 1 = 0 and 1 ^ 2 = 3), each one irecv, send, wait
        assertEquals(java.util.Arrays.asList("irecv 0", "send 0", "wait irecv 0", "irecv 3", "send 3", "wait irecv 3"), device.events);
    }

    @Test
    void allgatherByRecursiveDoubling() throws MPIException
    {
        force("allgather", Intracomm.BTe_ALLGATHER);
        comm.Allgather(new int[1], 0, 1, MPI.INT, new int[4], 0, 1, MPI.INT);
        assertEquals(java.util.Arrays.asList("irecv 0", "send 0", "wait irecv 0", "irecv 3", "send 3", "wait irecv 3"), device.events);
    }

    @Test
    void allgathervByRecursiveDoubling() throws MPIException
    {
        force("allgatherv", Intracomm.BTe_ALLGATHERV);
        comm.Allgatherv(new int[1], 0, 1, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
        assertEquals(java.util.Arrays.asList("irecv 0", "send 0", "wait irecv 0", "irecv 3", "send 3", "wait irecv 3"), device.events);
    }

    @Test
    void allgathervWithEveryProcess() throws MPIException
    {
        device.copiesAbove = -1;
        force("allgatherv", Intracomm.NB_ALLGATHERV);
        comm.Allgatherv(new int[1], 0, 1, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
        checkSchedule(true);
    }

    @Test
    void alltoallWithEveryProcess() throws MPIException
    {
        device.copiesAbove = -1;
        force("alltoall", Intracomm.NB1_ALLTOALL);
        comm.Alltoall(new int[4], 0, 1, MPI.INT, new int[4], 0, 1, MPI.INT);
        checkSchedule(true);
    }

    @Test
    void alltoallvWithEveryProcess() throws MPIException
    {
        device.copiesAbove = -1;
        force("alltoallv", Intracomm.NB1_ALLTOALLV);
        comm.Alltoallv(new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
        checkSchedule(true);
    }

    /** If every process of the ring sent before it posted its receive, a message that waits for its receive would block all of them */
    @Test
    void theBlockingRingOfReduceScatterPostsEachReceiveBeforeTheSend() throws MPIException
    {
        force("reducescatter", Intracomm.B_BKT_REDUCESCATTER);
        comm.Reduce_scatter(new int[4], 0, new int[1], 0, new int[] {1, 1, 1, 1}, MPI.INT, MPI.SUM);

        // three steps: the block of a neighbour comes from the next process (2) and goes to the previous one (0)
        assertEquals(java.util.Arrays.asList("irecv 2", "send 0", "wait irecv 2", "irecv 2", "send 0", "wait irecv 2", "irecv 2", "send 0", "wait irecv 2"), device.events);
    }

    /** A device that does not copy gets the overlap of the non-blocking sends, which a blocking send in turn would lose */
    @Test
    void aDeviceThatDoesNotCopyKeepsTheNonBlockingSendsOfAlltoall() throws MPIException
    {
        force("alltoall", Intracomm.NB1_ALLTOALL);
        comm.Alltoall(new int[4], 0, 1, MPI.INT, new int[4], 0, 1, MPI.INT);
        assertEquals(java.util.Arrays.asList("irecv 0", "irecv 3", "irecv 2", "isend 2", "isend 3", "isend 0", "wait isend 2", "wait isend 3", "wait isend 0", "wait irecv 0", "wait irecv 3", "wait irecv 2"),
                device.events);
    }

    @Test
    void aDeviceThatDoesNotCopyKeepsTheNonBlockingSendsOfAlltoallv() throws MPIException
    {
        force("alltoallv", Intracomm.NB1_ALLTOALLV);
        comm.Alltoallv(new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
        assertEquals(java.util.Arrays.asList("irecv 0", "irecv 3", "irecv 2", "isend 2", "isend 3", "isend 0", "wait isend 2", "wait isend 3", "wait isend 0", "wait irecv 0", "wait irecv 3", "wait irecv 2"),
                device.events);
    }

    @Test
    void aDeviceThatDoesNotCopyKeepsTheNonBlockingSendsOfAllgatherv() throws MPIException
    {
        force("allgatherv", Intracomm.NB_ALLGATHERV);
        comm.Allgatherv(new int[1], 0, 1, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
        assertEquals(java.util.Arrays.asList("isend 0", "isend 2", "isend 3", "irecv 0", "irecv 2", "irecv 3", "wait isend 0", "wait isend 2", "wait isend 3", "wait irecv 0", "wait irecv 2", "wait irecv 3"),
                device.events);
    }

    /** The choice follows the size of the message: a device that copies only the large ones keeps the overlap for the small ones */
    @Test
    void theScheduleDependsOnTheSizeOfTheMessage() throws MPIException
    {
        force("alltoall", Intracomm.NB1_ALLTOALL);
        device.copiesAbove = 100;

        // one int per process: 4 bytes, it is not copied
        comm.Alltoall(new int[4], 0, 1, MPI.INT, new int[4], 0, 1, MPI.INT);
        assertTrue(device.events.contains("isend 0"), "small messages keep the non-blocking sends: " + device.events);

        // 100 ints per process: 400 bytes, it is copied
        device.events.clear();
        comm.Alltoall(new int[400], 0, 100, MPI.INT, new int[400], 0, 100, MPI.INT);
        checkSchedule(true);
    }

    /**
     * With objects the receive of a device is in two phases: the size of the serialized objects arrives first and the receive of the data
     * is only posted when the process waits for the request. A blocking send of the data to a process that has only posted the first phase
     * (and is itself blocked in a send) never completes once the message is large enough for the rendezvous protocol, so the collectives keep
     * the non-blocking sends for them, also with a device that copies the data.
     */
    private void checkNoBlockingSends()
    {
        assertTrue(device.events.stream().anyMatch(e -> e.startsWith("isend")), "it sends: " + device.events);
        assertFalse(device.events.stream().anyMatch(e -> e.startsWith("send ")), "no blocking send of objects: " + device.events);
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInAlltoall() throws MPIException
    {
        comm.Alltoall(new Object[4], 0, 1, MPI.OBJECT, new Object[4], 0, 1, MPI.OBJECT);
        checkNoBlockingSends();
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInAlltoallWithADeviceThatCopies() throws MPIException
    {
        device.copiesAbove = -1;
        force("alltoall", Intracomm.NB1_ALLTOALL);
        comm.Alltoall(new Object[4], 0, 1, MPI.OBJECT, new Object[4], 0, 1, MPI.OBJECT);
        checkNoBlockingSends();
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInAlltoallv() throws MPIException
    {
        device.copiesAbove = -1;
        force("alltoallv", Intracomm.NB1_ALLTOALLV);
        comm.Alltoallv(new Object[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.OBJECT, new Object[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.OBJECT);
        checkNoBlockingSends();
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInAllgather() throws MPIException
    {
        force("allgather", Intracomm.BTe_ALLGATHER);
        comm.Allgather(new Object[1], 0, 1, MPI.OBJECT, new Object[4], 0, 1, MPI.OBJECT);
        checkNoBlockingSends();
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInAllgatherv() throws MPIException
    {
        device.copiesAbove = -1;

        for(int algorithm : new int[] {Intracomm.BTe_ALLGATHERV, Intracomm.NB_ALLGATHERV})
        {
            device.events.clear();
            force("allgatherv", algorithm);
            comm.Allgatherv(new Object[1], 0, 1, MPI.OBJECT, new Object[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.OBJECT);
            checkNoBlockingSends();
        }
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInTheRingAllgathers() throws MPIException
    {
        force("allgather", Intracomm.B_BKT_ALLGATHER);
        comm.Allgather(new Object[1], 0, 1, MPI.OBJECT, new Object[4], 0, 1, MPI.OBJECT);
        assertFalse(device.events.stream().anyMatch(e -> e.startsWith("send ")), "no blocking send of objects: " + device.events);

        device.events.clear();
        force("allgatherv", Intracomm.B_BKT_ALLGATHERV);
        comm.Allgatherv(new Object[1], 0, 1, MPI.OBJECT, new Object[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.OBJECT);
        assertFalse(device.events.stream().anyMatch(e -> e.startsWith("send ")), "no blocking send of objects: " + device.events);
    }

    /**
     * If every process sent in rank order, all of them would send to rank 0 first, then all to rank 1, and the network link of each node
     * would be idle most of the time: rank 1 of 4 starts with the next process, and receives in the order in which the others reach it.
     */
    @Test
    void theNonBlockingAlltoallStartsWithADifferentDestinationInEachProcess() throws MPIException
    {
        force("alltoall", Intracomm.NB_ALLTOALL);
        alltoallOfInts(1);
        assertEquals(java.util.Arrays.asList("isend 2", "isend 3", "isend 0", "recv 0", "recv 3", "recv 2", "wait isend 2", "wait isend 3", "wait isend 0"), device.events);
    }

    @Test
    void theNonBlockingAlltoallvStartsWithADifferentDestinationInEachProcess() throws MPIException
    {
        force("alltoallv", Intracomm.NB_ALLTOALLV);
        alltoallvOfInts();
        assertEquals(java.util.Arrays.asList("isend 2", "isend 3", "isend 0", "recv 0", "recv 3", "recv 2", "wait isend 2", "wait isend 3", "wait isend 0"), device.events);
    }

    /** The same with the blocking sends that follow all the receives (72 and 82, also what 71 and 81 do on a device that copies) */
    @Test
    void theBlockingSendsAfterTheReceivesStartWithADifferentDestinationInEachProcess() throws MPIException
    {
        List<String> expected = java.util.Arrays.asList("irecv 0", "irecv 3", "irecv 2", "send 2", "send 3", "send 0", "wait irecv 0", "wait irecv 3", "wait irecv 2");

        force("alltoall", Intracomm.NB2_ALLTOALL);
        alltoallOfInts(1);
        assertEquals(expected, device.events);

        device.events.clear();
        force("alltoallv", Intracomm.NB2_ALLTOALLV);
        alltoallvOfInts();
        assertEquals(expected, device.events);
    }

    @Test
    void objectsAreSentWithNonBlockingSendsInTheRingOfReduceScatter() throws MPIException
    {
        User_function nothing = new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype)
            {}
        };

        force("reducescatter", Intracomm.B_BKT_REDUCESCATTER);
        comm.Reduce_scatter(new Object[4], 0, new Object[1], 0, new int[] {1, 1, 1, 1}, MPI.OBJECT, new Op(nothing, true));
        checkNoBlockingSends();
    }

    /*
     * The default algorithm of Alltoall for small messages (73) was, in FastMPJ 1.0_7, every blocking send in rank order and then every
     * blocking receive. It hangs when a send waits for its receive, so the receives are posted first, which costs more than
     * the old order on a device whose sends of small messages are a copy in memory (smdev: about 1.9 times with 4 processes). The old
     * order is kept for the sizes that the device says complete without the receive, and only for primitives.
     */
    private void alltoallOfInts(int count) throws MPIException
    {
        comm.Alltoall(new int[count * SIZE], 0, count, MPI.INT, new int[count * SIZE], 0, count, MPI.INT);
    }

    private void alltoallvOfInts() throws MPIException
    {
        comm.Alltoallv(new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT, new int[4], 0, new int[] {1, 1, 1, 1}, new int[] {0, 1, 2, 3}, MPI.INT);
    }

    private void checkReceivesFirst()
    {
        assertFalse(device.events.stream().anyMatch(e -> e.startsWith("recv ")), "no blocking receive: " + device.events);
        assertTrue(device.events.get(0).startsWith("irecv"), "the receives come first: " + device.events);
        checkSchedule(true);
    }

    @Test
    void aDeviceThatCompletesTheSendWithoutTheReceiveSendsToEveryoneAndThenReceivesFromEveryone() throws MPIException
    {
        device.eagerUpTo = Integer.MAX_VALUE;
        alltoallOfInts(1);
        assertEquals(java.util.Arrays.asList("send 2", "send 3", "send 0", "recv 0", "recv 3", "recv 2"), device.events);
    }

    @Test
    void theEagerLimitIsInBytesAndAMessageOfExactlyTheLimitIsEager() throws MPIException
    {
        // 16 ints are 64 bytes
        device.eagerUpTo = 64;
        alltoallOfInts(16);
        assertEquals(java.util.Arrays.asList("send 2", "send 3", "send 0", "recv 0", "recv 3", "recv 2"), device.events);

        device.events.clear();
        device.eagerUpTo = 63;
        alltoallOfInts(16);
        checkReceivesFirst();
    }

    @Test
    void aDeviceThatDoesNotSayThatItIsEagerKeepsTheReceivesFirst() throws MPIException
    {
        alltoallOfInts(1);
        checkReceivesFirst();
    }

    @Test
    void aMessageAboveTheEagerLimitKeepsTheReceivesFirstEvenIfTheTableSelectsTheBlockingAlgorithm() throws MPIException
    {
        force("alltoall", Intracomm.B_ALLTOALL);
        device.eagerUpTo = 1000;
        alltoallOfInts(4096);
        checkReceivesFirst();
    }

    @Test
    void objectsKeepTheNonBlockingSendsWithAnEagerDevice() throws MPIException
    {
        device.eagerUpTo = Integer.MAX_VALUE;
        comm.Alltoall(new Object[4], 0, 1, MPI.OBJECT, new Object[4], 0, 1, MPI.OBJECT);
        checkNoBlockingSends();
        assertFalse(device.events.stream().anyMatch(e -> e.startsWith("recv ")), "no blocking receive: " + device.events);
    }
}
