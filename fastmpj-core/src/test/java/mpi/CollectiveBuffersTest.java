package mpi;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.sun.management.ThreadMXBean;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The collectives that combine or relay data need temporary arrays as large as the messages. A new array in each call costs the time to clear
 * and collect it, and a device that registers the memory of its messages (ibvdev) has to register each one, which can cost more than the
 * message itself: once the first calls have made the arrays, the next ones must use them again. Every algorithm is run as the root and as another process.
 */
class CollectiveBuffersTest
{
    private static final int SIZE = 4, COUNT = 16384, MESSAGE = COUNT * 4;
    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    private static Map<String, String> table;
    private static Map<String, String> original;

    private final int[] send = new int[2 * SIZE * COUNT], receive = new int[2 * SIZE * COUNT];
    private final int[] counts = {COUNT, COUNT, COUNT, COUNT}, displs = {0, COUNT, 2 * COUNT, 3 * COUNT}, gaps = {0, COUNT + 1, 2 * COUNT + 2, 3 * COUNT + 3};
    private final List<String> creators = new ArrayList<>();
    private int calls = 0;

    private interface Collective
    {
        void call(Intracomm comm) throws MPIException;
    }

    // The static field is read by reflection, so the compiler cannot check the type of the map
    @SuppressWarnings("unchecked")
    @BeforeEach
    void keepTheTable() throws Exception
    {
        Field properties = Intracomm.class.getDeclaredField("properties");

        properties.setAccessible(true);
        table = (Map<String, String>) properties.get(null);
        original = new HashMap<>(table);
    }

    @AfterEach
    void putTheTableBack()
    {
        table.clear();
        table.putAll(original);
    }

    private void run(String key, int first, int last, Collective collective) throws MPIException
    {
        for(int algorithm = first; algorithm <= last; algorithm++)
        {
            for(String cell : new String[] {"11", "12", "21", "22"})
                table.put(key + cell, String.valueOf(algorithm));

            run(key + " " + algorithm, collective);
        }
    }

    private void run(String name, Collective collective) throws MPIException
    {
        ProcessID[] pids = new ProcessID[SIZE];

        for(int i = 0; i < SIZE; i++)
            pids[i] = new ProcessID(i);

        for(int me = 0; me < SIZE; me++)
        {
            Intracomm comm = new Intracomm(new RecordingDevice(), new Group(pids, me), 10);

            collective.call(comm);
            collective.call(comm);

            long before = THREADS.getThreadAllocatedBytes(Thread.currentThread().getId());
            collective.call(comm);
            long created = THREADS.getThreadAllocatedBytes(Thread.currentThread().getId()) - before;

            calls++;

            if(created > MESSAGE / 2)
                creators.add(name + " in rank " + me + ": " + created / MESSAGE + " messages");
        }
    }

    private void check(int expectedCalls)
    {
        assertEquals(expectedCalls * SIZE, calls, "algorithms that were run");
        assertTrue(creators.isEmpty(), "these make new arrays in every call: " + creators);
    }

    @Test
    void theReductions() throws MPIException
    {
        run("reduce", 90, 92, c -> c.Reduce(send, 0, receive, 0, COUNT, MPI.INT, MPI.SUM, 0));
        run("allreduce", 100, 104, c -> c.Allreduce(send, 0, receive, 0, COUNT, MPI.INT, MPI.SUM));
        run("reducescatter", 110, 114, c -> c.Reduce_scatter(send, 0, receive, 0, counts, MPI.INT, MPI.SUM));
        run("scan", 120, 121, c -> c.Scan(send, 0, receive, 0, COUNT, MPI.INT, MPI.SUM));
        check(15);
    }

    @Test
    void theReductionsWithAnOperationThatIsNotCommutative() throws MPIException
    {
        User_function nothing = new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype)
            {}
        };
        Op ordered = new Op(nothing, false);

        run("ordered reduce", c -> c.Reduce(send, 0, receive, 0, COUNT, MPI.INT, ordered, 0));
        run("ordered reduce_scatter", c -> c.Reduce_scatter(send, 0, receive, 0, counts, MPI.INT, ordered));
        run("ordered scan", c -> c.Scan(send, 0, receive, 0, COUNT, MPI.INT, ordered));
        check(3);
    }

    @Test
    void theOperationsThatOnlyMoveData() throws MPIException
    {
        run("bcast", 1, 5, c -> c.Bcast(send, 0, COUNT, MPI.INT, 0));
        run("gather", 10, 13, c -> c.Gather(send, 0, COUNT, MPI.INT, receive, 0, COUNT, MPI.INT, 0));
        run("scatter", 20, 21, c -> c.Scatter(send, 0, COUNT, MPI.INT, receive, 0, COUNT, MPI.INT, 0));
        run("gatherv", 30, 33, c -> c.Gatherv(send, 0, COUNT, MPI.INT, receive, 0, counts, displs, MPI.INT, 0));
        run("scatterv", 40, 41, c -> c.Scatterv(send, 0, counts, displs, MPI.INT, receive, 0, COUNT, MPI.INT, 0));
        run("allgather", 50, 55, c -> c.Allgather(send, 0, COUNT, MPI.INT, receive, 0, COUNT, MPI.INT));
        run("allgatherv", 60, 65, c -> c.Allgatherv(send, 0, COUNT, MPI.INT, receive, 0, counts, displs, MPI.INT));
        run("alltoall", 70, 73, c -> c.Alltoall(send, 0, COUNT, MPI.INT, receive, 0, COUNT, MPI.INT));
        run("alltoallv", 80, 83, c -> c.Alltoallv(send, 0, counts, displs, MPI.INT, receive, 0, counts, displs, MPI.INT));
        check(37);
    }

    @Test
    void theBlocksThatDoNotFollowOneAnother() throws MPIException
    {
        run("gatherv", 30, 33, c -> c.Gatherv(send, 0, COUNT, MPI.INT, receive, 0, counts, gaps, MPI.INT, 0));
        run("scatterv", 40, 41, c -> c.Scatterv(send, 0, counts, gaps, MPI.INT, receive, 0, COUNT, MPI.INT, 0));
        run("allgatherv", 60, 65, c -> c.Allgatherv(send, 0, COUNT, MPI.INT, receive, 0, counts, gaps, MPI.INT));
        check(12);
    }
}
