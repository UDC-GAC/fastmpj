package es.udc.gac.fastmpj.runtime;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Exit;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Result;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Watched;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The processes are real ones, started with {@code sh}. */
class ProcessSupervisorTest
{
    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final List<Process> started = new ArrayList<>();

    @BeforeAll
    static void needsSh()
    {
        assumeTrue(!FMPJRuntimeUtil.OS_NAME.toLowerCase().contains("windows"), "the processes of the tests are started with sh");
    }

    private Watched process(int rank, String script) throws IOException
    {
        Process process = new ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start();
        started.add(process);
        return new Watched(process, rank, rank);
    }

    private Result supervise(Watched... processes) throws IOException
    {
        return ProcessSupervisor.supervise(List.of(processes), (line, rank) -> lines.add(rank + ":" + line));
    }

    @Test
    void ifEveryProcessEndsWithZeroThereIsNoFailureAndTheOutputIsRelayedByRank() throws IOException
    {
        Result result = supervise(process(0, "echo hello 0"), process(1, "echo hello 1; echo again 1"));

        assertNull(result.failure());
        assertEquals(2, result.exits().size());
        assertEquals(0, result.killed());
        assertEquals(List.of("0:hello 0", "1:again 1", "1:hello 1"), lines.stream().sorted().collect(Collectors.toList()));
    }

    @Test
    void theFailureIsTheProcessThatEndedWithAnErrorAndTheOthersAreKilled() throws IOException
    {
        long start = System.nanoTime();

        Result result = supervise(process(0, "exec sleep 30"), process(1, "echo failing; exit 3"));

        Exit failure = result.failure();
        assertNotNull(failure);
        assertEquals(1, failure.firstRank());
        assertEquals(3, failure.code());
        assertEquals(1, result.killed());
        assertTrue(lines.contains("1:failing"), lines.toString());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(15)) < 0, "the other process was not killed");
        assertFalse(started.get(0).isAlive());
    }

    @Test
    void theProcessesKilledByTheSupervisorAreNotCountedAsExits() throws IOException
    {
        Result result = supervise(process(0, "exec sleep 30"), process(1, "exit 3"));

        assertEquals(List.of(1), result.exits().stream().map(Exit::firstRank).collect(Collectors.toList()));
    }

    @Test
    void ifTheOthersFailAsAConsequenceTheFirstToFailIsTheFailure() throws IOException
    {
        // Rank 0 follows rank 1 a moment later, as a rank does when the connection to the one that failed breaks
        Result result = supervise(process(0, "sleep 0.5; exit 1"), process(1, "exit 3"));

        assertEquals(1, result.failure().firstRank());
        assertEquals(3, result.failure().code());
    }

    @Test
    void aProcessKilledByASignalHasTheCodeOf128PlusTheSignal() throws IOException
    {
        Result result = supervise(process(0, "exec sleep 30"), process(1, "kill -9 $$"));

        assertEquals(137, result.failure().code());
    }

    @Test
    void aProcessThatEndsWithZeroBeforeTheOthersIsNotAFailure() throws IOException
    {
        Result result = supervise(process(0, "sleep 1; echo end 0"), process(1, "exit 0"));

        assertNull(result.failure());
        assertEquals(2, result.exits().size());
        assertTrue(lines.contains("0:end 0"), lines.toString());
    }

    @Test
    void theLastLineWithoutTerminatorAndTheOutputOfAProcessThatFailedAreNotLost() throws IOException
    {
        Result result = supervise(process(0, "printf 'no newline'; exit 2"));

        assertEquals(2, result.failure().code());
        assertEquals(List.of("0:no newline"), lines);
    }

    @Test
    void ifTheThreadIsInterruptedTheProcessesAreKilled() throws IOException
    {
        Watched sleeping = process(0, "exec sleep 30");

        Thread.currentThread().interrupt();
        Result result = supervise(sleeping);

        assertFalse(Thread.currentThread().isInterrupted(), "the interruption was consumed");
        assertEquals(1, result.killed());
        assertNull(result.failure());
        assertFalse(started.get(0).isAlive());
    }

    @Test
    void whenTheJobIsStoppedFromOutsideTheProcessesThatWereKilledAreReportedWithTheirCodes() throws IOException
    {
        Watched sleeping = process(0, "exec sleep 30");

        Thread.currentThread().interrupt();
        Result result = supervise(sleeping);

        assertTrue(result.stopped());
        assertEquals(1, result.killedExits().size());
        assertEquals(143, result.killedExits().get(0).code());
        assertTrue(result.exits().isEmpty(), "what the supervisor kills is not an exit of the job");
    }

    @Test
    void whenARankFailsTheProcessesThatTheSupervisorKillsAreNotAStop() throws IOException
    {
        Result result = supervise(process(0, "exec sleep 30"), process(1, "exit 3"));

        assertFalse(result.stopped());
    }

    @Test
    void ifTheOutputCannotBeDeliveredTheProcessesAreKilled() throws IOException
    {
        Process process = process(0, "echo one; exec sleep 30").process;

        Result result = ProcessSupervisor.supervise(List.of(new Watched(process, 0, 0)), (line, rank) ->
        {
            throw new IOException("the client has gone");
        });

        assertEquals(1, result.killed());
        assertFalse(process.isAlive());
    }

    @Test
    void theRanksOfOneProcessAreItsRangeForSmdevAndOneRankPerProcessForTheOthers() throws IOException
    {
        Process a = process(0, "exit 0").process, b = process(0, "exit 0").process;
        int[] ranks = {4, 5, 6};

        List<Watched> multicore = Watched.of(JobSpec.builder().className("A").device("smdev").nprocs(3).build(), ranks, List.of(a));
        List<Watched> cluster = Watched.of(JobSpec.builder().className("A").device("niodev").nprocs(6).build(), new int[] {4, 5}, List.of(a, b));

        assertEquals(1, multicore.size());
        assertEquals(4, multicore.get(0).firstRank());
        assertEquals(6, multicore.get(0).lastRank());
        assertEquals(2, cluster.size());
        assertEquals(5, cluster.get(1).firstRank());
        assertEquals(5, cluster.get(1).lastRank());
    }

    @Test
    void theMessageSaysWhichRankFailedWhereAndWithWhatCode()
    {
        assertEquals("Job aborted: rank 1 on host n1 exited with code 3; terminating the remaining 2 processes",
                ProcessSupervisor.abortMessage(new Exit(1, 1, 3), "n1", 2));
    }

    @Test
    void theMessageNamesTheRangeOfRanksOfOneProcessAndOmitsTheEndOfNoProcesses()
    {
        assertEquals("Job aborted: ranks 0-3 on host n1 exited with code 1", ProcessSupervisor.abortMessage(new Exit(0, 3, 1), "n1", 0));
    }

    // ---- What a daemon needs to tell the client as it happens: the end of each process, after its output

    /** Records what the supervisor does, in order. */
    private final class Recorder implements ProcessSupervisor.Output
    {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<Exit> exited = new CopyOnWriteArrayList<>();
        volatile boolean othersAliveAtTheFirstExit = false;

        @Override
        public void line(String line, int rank) throws IOException
        {
            events.add("line " + rank + ":" + line);
        }

        @Override
        public void exited(Exit exit) throws IOException
        {
            if(exited.isEmpty())
                othersAliveAtTheFirstExit = started.stream().anyMatch(Process::isAlive);

            exited.add(exit);
            events.add("exit " + exit.firstRank() + ":" + exit.code());
        }

        @Override
        public void idle() throws IOException
        {
            events.add("idle");
        }
    }

    private Result supervise(Recorder recorder, Watched... processes)
    {
        return ProcessSupervisor.supervise(List.of(processes), recorder);
    }

    @Test
    void theEndOfAProcessIsReportedAfterAllItsOutputAndWhileTheOthersStillRun() throws IOException
    {
        Recorder recorder = new Recorder();

        Result result = supervise(recorder, process(0, "exec sleep 30"), process(1, "echo one; echo two; exit 3"));

        List<String> own = recorder.events.stream().filter(e -> e.startsWith("line 1:") || e.startsWith("exit 1:")).collect(Collectors.toList());
        assertEquals(List.of("line 1:one", "line 1:two", "exit 1:3"), own, recorder.events.toString());
        assertTrue(recorder.othersAliveAtTheFirstExit, "the failure was reported only after the others had been killed: the client would wait for nothing");
        assertEquals(3, result.failure().code());
    }

    @Test
    void theEndsAreReportedInTheOrderInWhichTheProcessesEnded() throws IOException
    {
        Recorder recorder = new Recorder();

        supervise(recorder, process(0, "sleep 1"), process(1, "sleep 0.5"), process(2, "exit 0"));

        assertEquals(List.of(2, 1, 0), recorder.exited.stream().map(Exit::firstRank).collect(Collectors.toList()));
    }

    @Test
    void aProcessThatTheSupervisorKillsIsNotReportedAsHavingEnded() throws IOException
    {
        Recorder recorder = new Recorder();

        supervise(recorder, process(0, "exec sleep 30"), process(1, "exit 3"));

        assertEquals(List.of(1), recorder.exited.stream().map(Exit::firstRank).collect(Collectors.toList()), recorder.events.toString());
    }

    @Test
    void theOutputIsFlushedWhenThereIsNothingMoreToRelayAndAtTheEnd() throws IOException
    {
        Recorder recorder = new Recorder();

        supervise(recorder, process(0, "echo first; sleep 0.5; echo second"));

        int first = recorder.events.indexOf("line 0:first");
        int second = recorder.events.indexOf("line 0:second");

        assertTrue(recorder.events.subList(first, second).contains("idle"), "a pause in the output has to flush what was relayed: " + recorder.events);
        assertEquals("idle", recorder.events.get(recorder.events.size() - 1), "the last thing that is done is to flush: " + recorder.events);
    }

    @Test
    void everyEndRecordsWhenItHappened() throws IOException
    {
        Recorder recorder = new Recorder();
        long before = System.nanoTime();

        supervise(recorder, process(0, "exit 0"));
        long after = System.nanoTime();

        long ended = recorder.exited.get(0).endedNanos();
        assertTrue(ended - before >= 0 && after - ended >= 0, "the time of the end of the process");
    }

    @Test
    void ifTheEndCannotBeDeliveredTheJobIsStoppedLikeWhenTheOutputCannot() throws IOException
    {
        ProcessSupervisor.Output broken = new ProcessSupervisor.Output()
        {
            @Override
            public void line(String line, int rank)
            {}

            @Override
            public void exited(Exit exit) throws IOException
            {
                throw new IOException("the client has gone");
            }
        };

        Result result = ProcessSupervisor.supervise(List.of(process(0, "exit 0"), process(1, "exec sleep 30")), broken);

        assertTrue(result.stopped());
        assertFalse(started.get(1).isAlive());
    }
}
