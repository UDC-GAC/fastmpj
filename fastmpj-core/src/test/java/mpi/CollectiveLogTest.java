package mpi;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the collectives log about the algorithm that they run: its name, and how often it is said. */
class CollectiveLogTest
{
    private static Arguments name(int tag, int option, String expected)
    {
        return Arguments.of(tag, option, expected);
    }

    // The names that the printImpl methods of the original code printed. Each collective has its default (the algorithm that
    // its dispatcher runs for a value that it does not know) in the last row
    static Stream<Arguments> names()
    {
        return Stream.of(
                name(Intracomm.BARRIER_TAG, Intracomm.DUPLEX_BARRIER, "Duplex Barrier (Gather+Bcast)"),
                name(Intracomm.BARRIER_TAG, Intracomm.DUPLEX_BARRIER_OPT, "Duplex Barrier OPT"),
                name(Intracomm.BARRIER_TAG, Intracomm.BT_BARRIER, "BT Barrier"),
                name(Intracomm.BARRIER_TAG, Intracomm.BTe_BARRIER, "BT (Exotic) Barrier"),
                name(Intracomm.BARRIER_TAG, -1, "Duplex Barrier OPT"),

                name(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, "MST Bcast"),
                name(Intracomm.BCAST_TAG, Intracomm.NB_BCAST, "Non-Blocking FT Bcast"),
                name(Intracomm.BCAST_TAG, Intracomm.B_BCAST, "Blocking FT Bcast"),
                name(Intracomm.BCAST_TAG, Intracomm.DUP_BCAST, "Duplex (Scatter+Allgather) Bcast"),
                name(Intracomm.BCAST_TAG, Intracomm.FaT_BCAST, "FaT Bcast"),
                name(Intracomm.BCAST_TAG, -1, "MST Bcast"),

                name(Intracomm.GATHER_TAG, Intracomm.MST_GATHER, "MST Gather"),
                name(Intracomm.GATHER_TAG, Intracomm.NB1_GATHER, "Non-Blocking 1 FT Gather"),
                name(Intracomm.GATHER_TAG, Intracomm.B_GATHER, "Blocking FT Gather"),
                name(Intracomm.GATHER_TAG, Intracomm.NB_GATHER, "Non-Blocking FT Gather"),
                name(Intracomm.GATHER_TAG, -1, "Non-Blocking FT Gather"),

                name(Intracomm.GATHERV_TAG, Intracomm.MST_GATHERV, "MST Gatherv"),
                name(Intracomm.GATHERV_TAG, Intracomm.NB1_GATHERV, "Non-Blocking 1 FT Gatherv"),
                name(Intracomm.GATHERV_TAG, Intracomm.B_GATHERV, "Blocking FT Gatherv"),
                name(Intracomm.GATHERV_TAG, Intracomm.NB_GATHERV, "Non-Blocking FT Gatherv"),
                name(Intracomm.GATHERV_TAG, -1, "Non-Blocking FT Gatherv"),

                name(Intracomm.SCATTER_TAG, Intracomm.MST_SCATTER, "MST Scatter"),
                name(Intracomm.SCATTER_TAG, Intracomm.NB_SCATTER, "Non-Blocking FT Scatter"),
                name(Intracomm.SCATTER_TAG, -1, "Non-Blocking FT Scatter"),

                name(Intracomm.SCATTERV_TAG, Intracomm.MST_SCATTERV, "MST Scatterv"),
                name(Intracomm.SCATTERV_TAG, Intracomm.NB_SCATTERV, "Non-Blocking FT Scatterv"),
                name(Intracomm.SCATTERV_TAG, -1, "Non-Blocking FT Scatterv"),

                name(Intracomm.ALLGATHER_TAG, Intracomm.NB_BDE_ALLGATHER, "Non-Blocking BDE Allgather"),
                name(Intracomm.ALLGATHER_TAG, Intracomm.B_BKT_ALLGATHER, "Blocking BKT Allgather"),
                name(Intracomm.ALLGATHER_TAG, Intracomm.DUPLEX_ALLGATHER, "Duplex Allgather"),
                name(Intracomm.ALLGATHER_TAG, Intracomm.NB_BKT_ALLGATHER, "Non-Blocking BKT Allgather"),
                name(Intracomm.ALLGATHER_TAG, Intracomm.NB_ALLGATHER, "Non-Blocking FT Allgather"),
                name(Intracomm.ALLGATHER_TAG, Intracomm.BTe_ALLGATHER, "BT (Exotic) Allgather"),
                name(Intracomm.ALLGATHER_TAG, -1, "Non-Blocking FT Allgather"),

                name(Intracomm.ALLGATHERV_TAG, Intracomm.NB_BDE_ALLGATHERV, "Non-Blocking BDE Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, Intracomm.B_BKT_ALLGATHERV, "Blocking BKT Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, Intracomm.DUPLEX_ALLGATHERV, "Duplex Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, Intracomm.NB_BKT_ALLGATHERV, "Non-Blocking BKT Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, Intracomm.NB_ALLGATHERV, "Non-Blocking FT Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, Intracomm.BTe_ALLGATHERV, "BT (Exotic) Allgatherv"),
                name(Intracomm.ALLGATHERV_TAG, -1, "Non-Blocking FT Allgatherv"),

                name(Intracomm.ALLTOALL_TAG, Intracomm.NB1_ALLTOALL, "Non-Blocking 1 FT Alltoall"),
                name(Intracomm.ALLTOALL_TAG, Intracomm.NB2_ALLTOALL, "Non-Blocking 2 FT Alltoall"),
                name(Intracomm.ALLTOALL_TAG, Intracomm.B_ALLTOALL, "Blocking FT Alltoall"),
                name(Intracomm.ALLTOALL_TAG, Intracomm.NB_ALLTOALL, "Non-Blocking FT Alltoall"),
                name(Intracomm.ALLTOALL_TAG, -1, "Non-Blocking 1 FT Alltoall"),

                name(Intracomm.ALLTOALLV_TAG, Intracomm.NB1_ALLTOALLV, "Non-Blocking 1 FT Alltoallv"),
                name(Intracomm.ALLTOALLV_TAG, Intracomm.NB2_ALLTOALLV, "Non-Blocking 2 FT Alltoallv"),
                name(Intracomm.ALLTOALLV_TAG, Intracomm.B_ALLTOALLV, "Blocking FT Alltoallv"),
                name(Intracomm.ALLTOALLV_TAG, Intracomm.NB_ALLTOALLV, "Non-Blocking FT Alltoallv"),
                name(Intracomm.ALLTOALLV_TAG, -1, "Non-Blocking 1 FT Alltoallv"),

                name(Intracomm.REDUCE_TAG, Intracomm.MST_REDUCE, "MST Reduce"),
                name(Intracomm.REDUCE_TAG, Intracomm.B_REDUCE, "Blocking FT Reduce"),
                name(Intracomm.REDUCE_TAG, Intracomm.NB_REDUCE, "Non-Blocking FT Reduce"),
                name(Intracomm.REDUCE_TAG, -1, "Non-Blocking FT Reduce"),

                name(Intracomm.ALLREDUCE_TAG, Intracomm.B_BDE_ALLREDUCE, "Blocking BDE Allreduce"),
                name(Intracomm.ALLREDUCE_TAG, Intracomm.NB_BDE_ALLREDUCE, "Non-Blocking BDE Allreduce"),
                name(Intracomm.ALLREDUCE_TAG, Intracomm.DUPLEX_ALLREDUCE, "Duplex Allreduce"),
                name(Intracomm.ALLREDUCE_TAG, Intracomm.NB_ALLREDUCE, "Non-Blocking FT Allreduce"),
                name(Intracomm.ALLREDUCE_TAG, Intracomm.BTe_ALLREDUCE, "BT (Exotic) Allreduce"),
                name(Intracomm.ALLREDUCE_TAG, -1, "Non-Blocking FT Allreduce"),

                name(Intracomm.REDUCE_SCATTER_TAG, Intracomm.B_BDE_REDUCESCATTER, "Blocking BDE ReduceScatter"),
                name(Intracomm.REDUCE_SCATTER_TAG, Intracomm.NB_BDE_REDUCESCATTER, "Non-Blocking BDE ReduceScatter"),
                name(Intracomm.REDUCE_SCATTER_TAG, Intracomm.B_BKT_REDUCESCATTER, "Blocking BKT ReduceScatter"),
                name(Intracomm.REDUCE_SCATTER_TAG, Intracomm.NB_BKT_REDUCESCATTER, "Non-Blocking BKT ReduceScatter"),
                name(Intracomm.REDUCE_SCATTER_TAG, Intracomm.DUPLEX_REDUCESCATTER, "Duplex ReduceScatter"),
                name(Intracomm.REDUCE_SCATTER_TAG, -1, "Duplex ReduceScatter"),

                name(Intracomm.SCAN_TAG, Intracomm.UN_SCAN, "OneToOne Scan"),
                name(Intracomm.SCAN_TAG, Intracomm.NB_SCAN, "Non-Blocking FT Scan"),
                name(Intracomm.SCAN_TAG, -1, "Non-Blocking FT Scan"));
    }

    @ParameterizedTest(name = "tag {0}, option {1}: {2}")
    @MethodSource("names")
    void everyAlgorithmHasItsName(int tag, int option, String expected)
    {
        assertEquals(expected, CollectiveLog.algorithmName(tag, option));
    }

    @Test
    void anOptionOfAnotherCollectiveIsTheDefaultOfThisOne()
    {
        // The dispatcher of Bcast runs MST for a value that is the algorithm of another collective
        assertEquals("MST Bcast", CollectiveLog.algorithmName(Intracomm.BCAST_TAG, Intracomm.NB_GATHER));
    }

    @Test
    void everyCollectiveHasItsName()
    {
        assertEquals("Barrier", CollectiveLog.operationName(Intracomm.BARRIER_TAG));
        assertEquals("Bcast", CollectiveLog.operationName(Intracomm.BCAST_TAG));
        assertEquals("Gather", CollectiveLog.operationName(Intracomm.GATHER_TAG));
        assertEquals("Gatherv", CollectiveLog.operationName(Intracomm.GATHERV_TAG));
        assertEquals("Scatter", CollectiveLog.operationName(Intracomm.SCATTER_TAG));
        assertEquals("Scatterv", CollectiveLog.operationName(Intracomm.SCATTERV_TAG));
        assertEquals("Allgather", CollectiveLog.operationName(Intracomm.ALLGATHER_TAG));
        assertEquals("Allgatherv", CollectiveLog.operationName(Intracomm.ALLGATHERV_TAG));
        assertEquals("Alltoall", CollectiveLog.operationName(Intracomm.ALLTOALL_TAG));
        assertEquals("Alltoallv", CollectiveLog.operationName(Intracomm.ALLTOALLV_TAG));
        assertEquals("Reduce", CollectiveLog.operationName(Intracomm.REDUCE_TAG));
        assertEquals("Allreduce", CollectiveLog.operationName(Intracomm.ALLREDUCE_TAG));
        assertEquals("Reduce_scatter", CollectiveLog.operationName(Intracomm.REDUCE_SCATTER_TAG));
        assertEquals("Scan", CollectiveLog.operationName(Intracomm.SCAN_TAG));
    }

    /** Captures what CollectiveLog logs, at the level that each test sets. */
    private Logger logger;
    private Handler handler;
    private Level before;
    private final List<LogRecord> records = new ArrayList<>();

    @BeforeEach
    void capture()
    {
        // The class is initialised first: the logger of java.util.logging that it uses must not be collected before the test sets it
        CollectiveLog.algorithmName(Intracomm.BCAST_TAG, Intracomm.MST_BCAST);
        logger = Logger.getLogger(CollectiveLog.class.getName());
        before = logger.getLevel();
        records.clear();
        handler = new Handler()
        {
            @Override
            public void publish(LogRecord record)
            {
                records.add(record);
            }

            @Override
            public void flush()
            {}

            @Override
            public void close()
            {}
        };
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
        logger.setUseParentHandlers(false);
    }

    @AfterEach
    void restore()
    {
        logger.removeHandler(handler);
        logger.setUseParentHandlers(true);
        logger.setLevel(before);
    }

    private List<String> messages(Level level)
    {
        return records.stream().filter(r -> r.getLevel() == level).map(LogRecord::getMessage).collect(Collectors.toList());
    }

    // JUL levels of the System.Logger levels: DEBUG is FINE and TRACE is FINER
    private static final Level DEBUG = Level.FINE;
    private static final Level TRACE = Level.FINER;

    @Test
    void nothingIsLoggedWhileTheLogIsOff()
    {
        logger.setLevel(Level.OFF);

        CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, 0, 1001, 64);

        assertEquals(List.of(), records);
    }

    @Test
    void nothingIsLoggedAtTheInfoLevel()
    {
        logger.setLevel(Level.INFO);

        CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, 0, 1002, 64);

        assertEquals(List.of(), records);
    }

    @Test
    void theDebugLevelSaysOnceWhichAlgorithmACollectiveUsesInACommunicatorOfThatSize()
    {
        logger.setLevel(DEBUG);

        for(int call = 0; call < 5; call++)
            CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, 3, 1003, 64 + call);

        assertEquals(List.of("Collective algorithm selected: operation=Bcast, algorithm=MST Bcast, commRank=3, commSize=1003, count=64"),
                messages(DEBUG));
        assertEquals(List.of(), messages(TRACE));
    }

    @Test
    void anotherAlgorithmAnotherCollectiveOrAnotherSizeIsSaidAgain()
    {
        logger.setLevel(DEBUG);

        CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, 0, 1004, 8);
        CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.NB_BCAST, 0, 1004, 8);
        CollectiveLog.selected(Intracomm.REDUCE_TAG, Intracomm.MST_REDUCE, 0, 1004, 8);
        CollectiveLog.selected(Intracomm.BCAST_TAG, Intracomm.MST_BCAST, 0, 1005, 8);

        assertEquals(4, messages(DEBUG).size(), messages(DEBUG).toString());
    }

    @Test
    void theTraceLevelSaysEveryCallAndTheDebugLineStillComesOnce()
    {
        logger.setLevel(TRACE);

        for(int call = 0; call < 3; call++)
            CollectiveLog.selected(Intracomm.ALLREDUCE_TAG, Intracomm.NB_ALLREDUCE, 1, 1006, 100 + call);

        assertEquals(1, messages(DEBUG).size(), messages(DEBUG).toString());
        List<String> calls = messages(TRACE);

        assertEquals(3, calls.size(), calls.toString());
        assertEquals("Collective call: operation=Allreduce, algorithm=Non-Blocking FT Allreduce, commRank=1, commSize=1006, count=100", calls.get(0));
        assertTrue(calls.get(2).endsWith("count=102"), calls.toString());
    }
}
