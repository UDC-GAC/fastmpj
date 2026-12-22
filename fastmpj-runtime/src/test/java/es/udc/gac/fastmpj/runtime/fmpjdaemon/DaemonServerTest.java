package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.TestClient.Event;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ErrorCode;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.FrameType;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The server of the daemon, with its real protocol over loopback sockets and ranks that are shell scripts: the script is the
 * "class" of the job and the rank is its first argument. The limits are small so that the tests are quick.
 */
@org.junit.jupiter.api.Timeout(value = 60, unit = java.util.concurrent.TimeUnit.SECONDS)
class DaemonServerTest
{
    private static final byte[] SECRET = new byte[Protocol.SECRET_LENGTH];

    private DaemonServer server;
    private Thread serving;
    private int port;
    private final List<Process> processes = new CopyOnWriteArrayList<>();

    private final DaemonServer.ProcessFactory shell = job ->
    {
        List<Process> started = new ArrayList<>();

        for(int rank : job.ranks())
        {
            Process process = new ProcessBuilder("sh", "-c", job.spec().className(), "sh", String.valueOf(rank)).redirectErrorStream(true).start();
            processes.add(process);
            started.add(process);
        }

        return started;
    };

    @BeforeAll
    static void needsSh()
    {
        SECRET[0] = 7;
        assumeTrue(!FMPJRuntimeUtil.OS_NAME.toLowerCase().contains("windows"), "the ranks of the tests are started with sh");
    }

    @AfterEach
    void stop() throws InterruptedException
    {
        if(server != null)
            server.stop();

        if(serving != null)
            serving.join(10_000);

        processes.forEach(Process::destroyForcibly);
    }

    private static ServerOptions quick()
    {
        return new ServerOptions().bind("127.0.0.1").timeoutMillis(1000).heartbeatMillis(200).productVersion("test");
    }

    private void start(ServerOptions options)
    {
        server = new DaemonServer(options, SECRET, shell);
        server.listen();
        port = server.port();
        serving = new Thread(server::serve, "test-daemon");
        serving.setDaemon(true);
        serving.start();
    }

    private void start()
    {
        start(quick());
    }

    private DaemonConnector.Probe probe(byte[] secret) throws IOException
    {
        return new DaemonConnector(secret, 1000, 200).probe("127.0.0.1", port);
    }

    private boolean stoppedWithin(long millis) throws InterruptedException
    {
        serving.join(millis);
        return !serving.isAlive();
    }

    @Test
    void aDaemonThatNobodyClaimsStopsItself() throws Exception
    {
        start(quick().claimMillis(400));

        assertTrue(stoppedWithin(5000), "the daemon was never claimed, so it ends");
        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close(), "and its port is free");
    }

    @Test
    void aDaemonThatIsClaimedInTimeKeepsRunning() throws Exception
    {
        start(quick().claimMillis(800));

        assertEquals(DaemonConnector.Probe.Status.RUNNING, probe(SECRET).status(), "the client that starts it checks it");
        assertFalse(stoppedWithin(2500), "and then it is not given up, however long it takes");
        assertEquals(DaemonConnector.Probe.Status.RUNNING, probe(SECRET).status());
    }

    @Test
    void aClientThatTheDaemonRefusesDoesNotClaimIt() throws Exception
    {
        start(quick().claimMillis(1500));

        byte[] other = new byte[Protocol.SECRET_LENGTH];

        other[0] = 9;
        assertEquals(DaemonConnector.Probe.Status.REFUSED, probe(other).status());
        assertTrue(stoppedWithin(6000), "a client with another secret is not the one that started it");
    }

    @Test
    void aDaemonWithoutADeadlineIsNeverGivenUp() throws Exception
    {
        start();

        assertFalse(stoppedWithin(1500));
    }

    private static JobSpec job(String script, int nprocs)
    {
        return JobSpec.builder().className(script).device("niodev").nprocs(nprocs).wdir("/tmp").build();
    }

    private static List<String> hosts(int n)
    {
        List<String> hosts = new ArrayList<>();

        for(int i = 0; i < n; i++)
            hosts.add("host" + i);

        return hosts;
    }

    private TestClient client() throws IOException
    {
        return TestClient.connect(port, SECRET);
    }

    private static boolean until(int millis, BooleanSupplier condition) throws InterruptedException
    {
        long deadline = System.nanoTime() + millis * 1_000_000L;

        while(!condition.getAsBoolean())
        {
            if(System.nanoTime() > deadline)
                return false;

            Thread.sleep(10);
        }

        return true;
    }

    private boolean allDead()
    {
        return processes.stream().noneMatch(Process::isAlive);
    }

    /** Runs a job to its end and returns what the daemon said, without the heartbeats. */
    private List<Event> run(String script, int[] ranks) throws IOException
    {
        try(TestClient client = client())
        {
            client.startJob(job(script, ranks.length), ranks, hosts(ranks.length));
            return client.readUntil(FrameType.JOB_FINISHED);
        }
    }

    private static List<String> texts(List<Event> events, FrameType type)
    {
        return events.stream().filter(e -> e.type == type).map(e -> e.text).collect(Collectors.toList());
    }

    // ---- Orders

    @Test
    void aPingIsAnsweredWithAPong() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.send(FrameType.PING);

            assertEquals(FrameType.PONG, client.next().type);
        }
    }

    @Test
    void aDaemonWithoutJobsListsNone() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.send(FrameType.LIST_JOBS);

            assertEquals("[]", client.next().text);
        }
    }

    @Test
    void aStopOrderIsAnsweredTheServerEndsAndThePortIsFree() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.send(FrameType.STOP);

            assertEquals("0", client.next().text);
        }

        serving.join(5000);
        assertFalse(serving.isAlive(), "serve() did not return after a stop order");
        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close());
    }

    // ---- Jobs

    @Test
    void aJobIsAcceptedWithAnIdItsOutputComesBeforeTheEndOfEachRankAndItFinishes() throws IOException
    {
        start();

        List<Event> events = run("echo hello $1; echo again $1", new int[] {0, 1});

        assertEquals("1", events.get(0).text);
        assertEquals(FrameType.JOB_ACCEPTED, events.get(0).type);
        assertEquals(FrameType.JOB_FINISHED, events.get(events.size() - 1).type);

        for(int rank = 0; rank < 2; rank++)
        {
            String own = String.valueOf(rank);
            int exited = events.indexOf(events.stream().filter(e -> e.type == FrameType.RANK_EXITED && e.text.startsWith(own + ":")).findFirst().get());
            String output = events.subList(0, exited).stream().filter(e -> e.type == FrameType.RANK_OUTPUT && e.text.startsWith(own + ":")).map(e -> e.text.substring(2))
                    .collect(Collectors.joining());

            assertEquals("hello " + rank + "\nagain " + rank + "\n", output, "the output of rank " + rank + " has to arrive before its end: " + events);
        }

        assertEquals(List.of("0:0", "1:0").stream().sorted().collect(Collectors.toList()), texts(events, FrameType.RANK_EXITED).stream().sorted().collect(Collectors.toList()));
    }

    @Test
    void theIdsOfTheJobsGrowFromOne() throws IOException
    {
        start();

        assertEquals("1", run("true", new int[] {0}).get(0).text);
        assertEquals("2", run("true", new int[] {0}).get(0).text);
        assertEquals("3", run("true", new int[] {0}).get(0).text);
    }

    @Test
    void theTagIsAddedToEveryLineOfTheOutputWhenTheJobAsksForIt() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(JobSpec.builder().className("echo one; echo two").device("niodev").nprocs(1).tagOutput(true).wdir("/tmp").build(), new int[] {0}, hosts(1));

            String output = texts(client.readUntil(FrameType.JOB_FINISHED), FrameType.RANK_OUTPUT).stream().map(t -> t.substring(2)).collect(Collectors.joining());

            assertEquals("[0]one\n[0]two\n", output);
        }
    }

    @Test
    void whatTheStarterHasToTellTheUserComesFirstWithTheOutputOfTheRanks() throws IOException
    {
        DaemonServer.ProcessFactory noticing = new DaemonServer.ProcessFactory()
        {
            @Override
            public List<Process> start(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJob job) throws IOException
            {
                return shell.start(job);
            }

            @Override
            public List<Process> start(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.StartJob job, java.util.function.Consumer<String> notices) throws IOException
            {
                notices.accept("WARNING: something that the user has to know");
                return shell.start(job);
            }
        };

        server = new DaemonServer(quick(), SECRET, noticing);
        server.listen();
        port = server.port();
        serving = new Thread(server::serve, "test-daemon");
        serving.setDaemon(true);
        serving.start();

        List<Event> events = run("echo hello", new int[] {0});
        String output = texts(events, FrameType.RANK_OUTPUT).stream().map(t -> t.substring(2)).collect(Collectors.joining());

        assertEquals("WARNING: something that the user has to know\nhello\n", output);
    }

    @Test
    void manyLinesTravelInFewFramesAndNoFrameIsAboveTheBlockSize() throws IOException
    {
        start();

        List<Event> events = run("i=0; while [ $i -lt 20000 ]; do echo line $1 $i; i=$((i+1)); done", new int[] {0});

        long lines = texts(events, FrameType.RANK_OUTPUT).stream().mapToLong(t -> t.chars().filter(c -> c == '\n').count()).sum();
        long frames = events.stream().filter(e -> e.type == FrameType.RANK_OUTPUT).count();

        assertEquals(20000, lines);
        assertTrue(frames < 200, frames + " frames for 20000 lines: a line per frame would be 20000");
        assertTrue(events.stream().filter(e -> e.type == FrameType.RANK_OUTPUT).allMatch(e -> e.text.length() <= 64 * 1024 + 16), "a block is at most 64 KiB");
    }

    @Test
    void aRankThatFailsIsReportedAtOnceWhileTheOthersStillRunAndThenTheyAreKilled() throws Exception
    {
        start();
        long begin = System.nanoTime();

        try(TestClient client = client())
        {
            client.startJob(job("if [ $1 = 1 ]; then echo failing; exit 3; fi; exec sleep 30", 2), new int[] {0, 1}, hosts(2));

            List<Event> events = client.readUntil(FrameType.JOB_FINISHED);

            assertTrue(texts(events, FrameType.RANK_EXITED).contains("1:3"), events.toString());
            assertTrue((System.nanoTime() - begin) / 1_000_000 < 15_000, "the rank that did not fail was not killed");
            assertEquals(List.of("1:3"), texts(events, FrameType.RANK_EXITED), "what the daemon kills is not an end of the job: " + events);
        }

        assertTrue(until(5000, this::allDead));
    }

    @Test
    void theRanksOfASmdevJobAreNotStartedAndTheClientIsToldWhy() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(JobSpec.builder().className("true").device("smdev").nprocs(2).wdir("/tmp").build(), new int[] {0, 1}, hosts(2));

            Event refusal = client.next();

            assertEquals(FrameType.ERROR, refusal.type);
            assertTrue(refusal.text.startsWith("UNSUPPORTED: smdev runs on the machine where the job is launched; use -dev niodev for jobs on daemons"), refusal.text);
            assertTrue(client.closedWithin(2000));
        }

        assertTrue(processes.isEmpty());
    }

    @Test
    void aJobWhoseHostsDoNotMatchItsProcessesIsRefusedAsMalformed() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("true", 3), new int[] {0, 1}, hosts(2));

            assertTrue(client.next().text.startsWith("MALFORMED"));
        }
    }

    @Test
    void aRankOutsideTheJobOrRepeatedIsRefusedAsMalformed() throws IOException
    {
        start();

        for(int[] ranks : new int[][] {{0, 5}, {1, 1}, {-1}, {}})
        {
            try(TestClient client = client())
            {
                client.startJob(job("true", 2), ranks, hosts(2));

                assertTrue(client.next().text.startsWith("MALFORMED"), java.util.Arrays.toString(ranks));
            }
        }

        assertTrue(processes.isEmpty());
    }

    @Test
    void aSecondJobOnTheSameConnectionIsRefused() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("exec sleep 30", 1), new int[] {0}, hosts(1));
            assertEquals(FrameType.JOB_ACCEPTED, client.next().type);

            client.startJob(job("true", 1), new int[] {0}, hosts(1));

            assertTrue(client.readUntil(FrameType.ERROR).stream().anyMatch(e -> e.text.startsWith("UNSUPPORTED")));
        }
    }

    @Test
    void aProcessThatCannotBeStartedIsReportedAndTheDaemonGoesOn() throws IOException
    {
        DaemonServer.ProcessFactory broken = job ->
        {
            throw new IOException("Cannot run program \"java\"");
        };
        server = new DaemonServer(quick(), SECRET, broken);
        server.listen();
        port = server.port();
        serving = new Thread(server::serve);
        serving.setDaemon(true);
        serving.start();

        try(TestClient client = client())
        {
            client.startJob(job("true", 1), new int[] {0}, hosts(1));

            List<Event> events = client.readUntil(FrameType.ERROR);

            assertTrue(events.get(events.size() - 1).text.contains("Cannot run program"), events.toString());
        }

        try(TestClient client = client())
        {
            client.send(FrameType.PING);
            assertEquals(FrameType.PONG, client.next().type);
        }
    }

    // ---- A job that is stopped

    @Test
    void theOwnerCancelsItsJobTheRanksAreKilledAndTheDaemonFinishesTheJobWithoutReportingThem() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("echo start $1; exec sleep 30", 2), new int[] {0, 1}, hosts(2));
            assertEquals(FrameType.JOB_ACCEPTED, client.next().type);
            assertTrue(until(5000, () -> processes.size() == 2));

            client.out.cancelJob(1);
            client.out.flush();

            List<Event> events = client.readUntil(FrameType.JOB_FINISHED);

            assertTrue(texts(events, FrameType.RANK_EXITED).isEmpty(), "the owner asked for it: " + events);
            assertEquals(FrameType.JOB_FINISHED, events.get(events.size() - 1).type);
        }

        assertTrue(allDead());
    }

    @Test
    void aCancelOfAJobThatTheConnectionDoesNotOwnIsRefusedAndTheJobGoesOn() throws Exception
    {
        start();

        try(TestClient owner = client(); TestClient other = client())
        {
            owner.startJob(job("exec sleep 30", 1), new int[] {0}, hosts(1));
            assertEquals(FrameType.JOB_ACCEPTED, owner.next().type);

            other.out.cancelJob(1);
            other.out.flush();

            assertTrue(until(5000, () -> processes.size() == 1), "the job did not start");
            assertTrue(other.next().text.startsWith("UNSUPPORTED"));
            assertTrue(processes.get(0).isAlive(), "the job of somebody else was cancelled");
        }
    }

    @Test
    void anOrderToKillAJobFromAnotherConnectionStopsItAndTheOwnerIsToldOfTheRanksThatDied() throws Exception
    {
        start();

        try(TestClient owner = client(); TestClient other = client())
        {
            owner.startJob(job("exec sleep 30", 2), new int[] {0, 1}, hosts(2));
            assertEquals(FrameType.JOB_ACCEPTED, owner.next().type);
            assertTrue(until(5000, () -> processes.size() == 2));

            other.out.kill(1);
            other.out.flush();

            assertEquals("1", other.next().text, "Done says how many jobs were killed");

            List<Event> events = owner.readUntil(FrameType.JOB_FINISHED);

            assertEquals(List.of("0:143", "1:143").stream().sorted().collect(Collectors.toList()),
                    texts(events, FrameType.RANK_EXITED).stream().sorted().collect(Collectors.toList()), events.toString());
        }

        assertTrue(allDead());
    }

    @Test
    void anOrderToKillEveryJobStopsAllOfThem() throws Exception
    {
        start();

        try(TestClient a = client(); TestClient b = client(); TestClient admin = client())
        {
            a.startJob(job("exec sleep 30", 1), new int[] {0}, hosts(1));
            b.startJob(job("exec sleep 30", 1), new int[] {0}, hosts(1));
            assertEquals(FrameType.JOB_ACCEPTED, a.next().type);
            assertEquals(FrameType.JOB_ACCEPTED, b.next().type);

            admin.out.kill(0);
            admin.out.flush();

            assertEquals("2", admin.next().text);

            for(TestClient owner : List.of(a, b))
            {
                List<Event> events = owner.readUntil(FrameType.JOB_FINISHED);
                assertEquals(FrameType.JOB_FINISHED, events.get(events.size() - 1).type, events.toString());
            }
        }
    }

    @Test
    void anOrderToKillAJobThatDoesNotExistKillsNone() throws IOException
    {
        start();

        try(TestClient client = client())
        {
            client.out.kill(999);
            client.out.flush();

            assertEquals("0", client.next().text);
        }
    }

    @Test
    void theJobsThatRunAreListedWithTheirIdTheirRanksAndTheirClient() throws Exception
    {
        start();

        try(TestClient owner = client(); TestClient other = client())
        {
            owner.startJob(job("exec sleep 30", 3), new int[] {1, 2}, hosts(3));
            assertEquals(FrameType.JOB_ACCEPTED, owner.next().type);

            other.send(FrameType.LIST_JOBS);
            String list = other.next().text;

            assertTrue(list.contains("job 1: ranks 1-2") && list.contains("client 127.0.0.1"), list);
        }
    }

    // ---- A client that is lost

    @Test
    void ifTheClientDiesTheJobIsCancelledAndItsRanksKilledAtOnce() throws Exception
    {
        start();
        TestClient client = client();
        client.startJob(job("exec sleep 30", 2), new int[] {0, 1}, hosts(2));
        assertEquals(FrameType.JOB_ACCEPTED, client.next().type);
        assertTrue(until(5000, () -> processes.size() == 2));

        client.close();

        assertTrue(until(5000, this::allDead), "the ranks of a job whose client has gone are still running");
        assertTrue(until(2000, () -> jobsListed() == 0), "the job is still listed");
    }

    @Test
    void ifTheClientStopsAnsweringTheJobIsCancelledAfterTheLimitOfSilence() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("exec sleep 30", 1), new int[] {0}, hosts(1));
            assertEquals(FrameType.JOB_ACCEPTED, client.next().type);

            assertTrue(until(5000, () -> processes.size() == 1), "the job did not start");

            // The client says nothing: not a byte, not a heartbeat. The limit is three heartbeats of 200 ms
            long begin = System.nanoTime();
            assertTrue(until(5000, this::allDead), "the job of a client that is silent was not cancelled");
            long waited = (System.nanoTime() - begin) / 1_000_000;

            assertTrue(waited >= 400 && waited < 3000, "the job was cancelled after " + waited + " ms, the limit is 600 ms");
        }
    }

    @Test
    void aClientThatSendsHeartbeatsKeepsItsQuietJobForLongerThanTheLimit() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("sleep 2; echo end $1", 1), new int[] {0}, hosts(1));
            assertEquals(FrameType.JOB_ACCEPTED, client.next().type);

            // Three times the limit of silence, and the job is quiet: only the heartbeats keep it
            for(int i = 0; i < 10; i++)
            {
                client.send(FrameType.HEARTBEAT);
                Thread.sleep(200);
            }

            List<Event> events = client.readUntil(FrameType.JOB_FINISHED);

            assertEquals("0:end 0\n", texts(events, FrameType.RANK_OUTPUT).get(0));
            assertEquals(List.of("0:0"), texts(events, FrameType.RANK_EXITED));
        }
    }

    @Test
    void theDaemonSendsHeartbeatsWhileAJobIsQuietAndOnlyThen() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("sleep 1; echo end $1", 1), new int[] {0}, hosts(1));
            int heartbeats = 0;
            long begin = System.nanoTime();

            while(true)
            {
                FrameType type = client.in.next();

                if(type == FrameType.HEARTBEAT)
                {
                    heartbeats++;
                    client.send(FrameType.HEARTBEAT);
                }

                if(type == FrameType.JOB_FINISHED)
                    break;
            }

            long ms = (System.nanoTime() - begin) / 1_000_000;
            assertTrue(heartbeats >= 2 && heartbeats <= ms / 200 + 1, heartbeats + " heartbeats in " + ms + " ms with an interval of 200 ms");
        }
    }

    @Test
    void aJobThatPrintsAllTheTimeNeedsNoHeartbeatsFromTheDaemon() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("i=0; while [ $i -lt 40 ]; do echo tick $i; sleep 0.05; i=$((i+1)); done", 1), new int[] {0}, hosts(1));
            int heartbeats = 0;

            while(true)
            {
                FrameType type = client.in.next();

                if(type == FrameType.HEARTBEAT)
                    heartbeats++;

                if(type == FrameType.JOB_FINISHED)
                    break;

                client.send(FrameType.HEARTBEAT);
            }

            assertEquals(0, heartbeats, "the output of the job is traffic enough");
        }
    }

    // ---- Connections that are not clients

    @Test
    void aClientWithAnotherSecretIsRefusedAndTheDaemonGoesOn() throws IOException
    {
        start();
        byte[] other = new byte[Protocol.SECRET_LENGTH];

        TestClient intruder = TestClient.raw(port, 5000);
        es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake handshake = new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake(other);
        handshake.hello(intruder.out);

        assertThrows(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ProtocolException.class, () -> handshake.complete(intruder.in, intruder.out));
        intruder.close();

        try(TestClient client = client())
        {
            client.send(FrameType.PING);
            assertEquals(FrameType.PONG, client.next().type);
        }
    }

    @Test
    void garbageOnConnectionsDoesNotHurtTheDaemon() throws Exception
    {
        start();
        java.util.Random random = new java.util.Random(7);

        for(int i = 0; i < 100; i++)
        {
            try(Socket socket = new Socket("127.0.0.1", port))
            {
                byte[] junk = new byte[random.nextInt(100)];
                random.nextBytes(junk);
                socket.getOutputStream().write(junk);
            }
        }

        try(TestClient client = client())
        {
            client.send(FrameType.PING);
            assertEquals(FrameType.PONG, client.next().type);
        }
    }

    @Test
    void aConnectionThatSaysNothingDoesNotBlockTheOthersAndIsClosedAfterTheTimeout() throws Exception
    {
        start();

        try(TestClient mute = TestClient.raw(port, 5000))
        {
            try(TestClient client = client())
            {
                client.send(FrameType.PING);
                assertEquals(FrameType.PONG, client.next().type);
            }

            assertTrue(mute.closedWithin(3000), "a connection that never says anything is kept for ever");
        }
    }

    @Test
    void theConnectionsOverTheLimitAreRefusedAsBusyAndTheirSlotsAreFreed() throws Exception
    {
        start(quick().maxConnections(3));
        List<TestClient> open = new ArrayList<>();

        try
        {
            for(int i = 0; i < 3; i++)
                open.add(client());

            TestClient fourth = TestClient.raw(port, 5000);
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake handshake = new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake(SECRET);
            handshake.hello(fourth.out);

            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException refusal = assertThrows(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException.class,
                    () -> handshake.complete(fourth.in, fourth.out));
            fourth.close();

            assertEquals(ErrorCode.BUSY, refusal.code());

            open.remove(0).close();

            assertTrue(until(5000, () ->
            {
                try(TestClient client = client())
                {
                    client.send(FrameType.PING);
                    return client.next().type == FrameType.PONG;
                }
                catch(IOException e)
                {
                    return false;
                }
            }), "the slot of a closed connection was not freed");
        }
        finally
        {
            open.forEach(TestClient::close);
        }
    }

    // a and b are never used: they only have to keep the two handshake slots taken until the end of the test
    @SuppressWarnings("try")
    @Test
    void onlyAFewConnectionsCanBeInTheHandshakeAtTheSameTime() throws Exception
    {
        start(quick().maxHandshakes(2).timeoutMillis(1500));

        try(TestClient a = TestClient.raw(port, 5000); TestClient b = TestClient.raw(port, 5000))
        {
            Thread.sleep(200);
            TestClient third = TestClient.raw(port, 5000);
            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake handshake = new es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.ClientHandshake(SECRET);
            handshake.hello(third.out);

            es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException refusal = assertThrows(es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.RefusedException.class,
                    () -> handshake.complete(third.in, third.out));
            third.close();

            assertEquals(ErrorCode.BUSY, refusal.code());
        }
    }

    @Test
    void threadsAndConnectionsAreNotLeakedByJobsAndClients() throws Exception
    {
        start();
        int before = daemonThreads();

        for(int i = 0; i < 20; i++)
            run("echo $1", new int[] {0});

        for(int i = 0; i < 20; i++)
        {
            try(TestClient client = client())
            {
                client.send(FrameType.PING);
                client.next();
            }
        }

        assertTrue(until(5000, () -> daemonThreads() <= before), "threads of the daemon: " + before + " at the start, " + daemonThreads() + " after 20 jobs and 20 pings");
    }

    // ---- Starting and stopping

    @Test
    void stoppingTheDaemonKillsTheJobsThatRun() throws Exception
    {
        start();

        try(TestClient client = client())
        {
            client.startJob(job("exec sleep 30", 2), new int[] {0, 1}, hosts(2));
            assertEquals(FrameType.JOB_ACCEPTED, client.next().type);
            assertTrue(until(5000, () -> processes.size() == 2));

            server.stop();

            assertTrue(until(10_000, this::allDead));
        }
    }

    @Test
    void aDaemonBoundToAnAddressDoesNotListenOnTheOthers() throws Exception
    {
        start(quick().bind("127.0.0.2"));

        try(Socket socket = new Socket())
        {
            socket.connect(new java.net.InetSocketAddress("127.0.0.2", port), 2000);
        }

        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close());
    }

    @Test
    void anAddressThatIsNotOfThisMachineIsReportedWithTheNameOfTheSetting()
    {
        server = new DaemonServer(quick().bind("no.such.host.invalid"), SECRET, shell);

        FMPJConfigException e = assertThrows(FMPJConfigException.class, server::listen);

        assertTrue(e.getMessage().contains("fmpjDaemonBind") && e.getMessage().contains("no.such.host.invalid"), e.getMessage());
        server = null;
    }

    @Test
    void aPortThatIsTakenIsReportedAsAnotherDaemonThatMayBeRunning() throws Exception
    {
        try(ServerSocket taken = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")))
        {
            server = new DaemonServer(quick().port(taken.getLocalPort()), SECRET, shell);

            FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, server::listen);

            assertTrue(e.getMessage().contains("can not start") && e.getMessage().contains("already be running"), e.getMessage());
            server = null;
        }
    }

    private int jobsListed()
    {
        try(TestClient client = client())
        {
            client.send(FrameType.LIST_JOBS);
            String list = client.next().text;
            return list.equals("[]") ? 0 : list.split("job ").length - 1;
        }
        catch(IOException e)
        {
            return -1;
        }
    }

    private static int daemonThreads()
    {
        return (int) Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("fmpjd-")).count();
    }
}
