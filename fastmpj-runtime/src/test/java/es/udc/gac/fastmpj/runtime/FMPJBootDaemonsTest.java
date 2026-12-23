package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.ServerOptions;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol;
import es.udc.gac.fastmpj.runtime.launcher.FakeLauncher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Starting the daemons of many machines, against real daemons on the loopback addresses 127.0.0.n (one port, as in a cluster) and a
 * launcher that "starts" them after a delay, as a JVM that boots takes a while. The wait for a daemon that does not answer is
 * short here: a window of a fraction of a second where the command waits three seconds.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class FMPJBootDaemonsTest
{
    private static final byte[] SECRET = new byte[Protocol.SECRET_LENGTH];
    private static final byte[] OTHER_SECRET = new byte[Protocol.SECRET_LENGTH];
    private static final int TIMEOUT_MILLIS = 1000;
    private static final long WINDOW_MILLIS = 300;

    @TempDir
    Path dir;

    private final List<DaemonServer> servers = new CopyOnWriteArrayList<>();
    private final List<Thread> serving = new CopyOnWriteArrayList<>();
    private final List<ServerSocket> sockets = new CopyOnWriteArrayList<>();
    /** The machines where the daemon that the launcher starts belongs to another user. */
    private final List<String> usersOfOthers = new CopyOnWriteArrayList<>();
    private int port;
    private PrintStream originalOut;
    private ByteArrayOutputStream captured;

    @BeforeEach
    void setUp() throws IOException
    {
        SECRET[0] = 5;
        OTHER_SECRET[0] = 77;

        try(ServerSocket probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.2")))
        {
            port = probe.getLocalPort();
        }
        catch(IOException e)
        {
            assumeTrue(false, "127.0.0.2 cannot be bound: " + e);
        }

        originalOut = System.out;
        captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void tearDown() throws Exception
    {
        System.setOut(originalOut);

        for(DaemonServer server : servers)
            server.stop();

        for(Thread thread : serving)
            thread.join(10_000);

        for(ServerSocket socket : sockets)
            socket.close();
    }

    private static String address(int n)
    {
        return "127.0.0." + n;
    }

    private void startDaemon(String host, byte[] secret) throws IOException
    {
        DaemonServer server = new DaemonServer(new ServerOptions().port(port).bind(host).timeoutMillis(TIMEOUT_MILLIS).heartbeatMillis(200)
                .productVersion("test"), secret, job -> List.of());
        server.listen();
        Thread thread = new Thread(server::serve, "test-daemon-" + host);
        thread.setDaemon(true);
        thread.start();
        servers.add(server);
        serving.add(thread);
    }

    private String running(int n) throws IOException
    {
        startDaemon(address(n), SECRET);

        return address(n);
    }

    private String ofAnotherUser(int n) throws IOException
    {
        byte[] other = new byte[Protocol.SECRET_LENGTH];
        other[0] = 77;
        startDaemon(address(n), other);

        return address(n);
    }

    private FakeLauncher launcher(Map<String, Long> delays, Map<String, String> failures, boolean startsDaemons) throws IOException
    {
        Path home = dir.resolve("home");
        Files.createDirectories(home.resolve("lib"));

        return new FakeLauncher(FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString()), null),
                host -> startDaemon(host, usersOfOthers.contains(host) ? OTHER_SECRET : SECRET), delays, failures, startsDaemons);
    }

    private FakeLauncher launcher(Map<String, Long> delays) throws IOException
    {
        return launcher(delays, Map.of(), true);
    }

    private static DaemonConnector connector()
    {
        return new DaemonConnector(SECRET, TIMEOUT_MILLIS, 200);
    }

    private FMPJBoot.Result launch(FakeLauncher launcher, List<String> machines, boolean detailed)
    {
        return FMPJBoot.launchDaemons(launcher, machines, port, machines.size(), connector(), 32, detailed, WINDOW_MILLIS);
    }

    private List<String> lines()
    {
        return List.of(captured.toString(StandardCharsets.UTF_8).split("\n")).stream().filter(l -> !l.isEmpty()).collect(Collectors.toList());
    }

    private String line(String host, String what)
    {
        return host + ": Starting fmpjd in port " + port + "..." + what;
    }

    private static long millis(Runnable work)
    {
        long start = System.nanoTime();
        work.run();

        return (System.nanoTime() - start) / 1_000_000;
    }

    private static Map<String, Long> delays(long millis, String... hosts)
    {
        Map<String, Long> delays = new HashMap<>();

        for(String host : hosts)
            delays.put(host, millis);

        return delays;
    }

    @Test
    void startsTheDaemonsThatAreNotRunningAndOnlyThose() throws IOException
    {
        List<String> machines = List.of(running(11), address(12), address(13), address(14), running(15));
        FakeLauncher launcher = launcher(delays(150, address(12), address(13), address(14)));

        FMPJBoot.Result result = launch(launcher, machines, true);

        assertEquals(5, result.running());
        assertEquals(List.of(address(12), address(13), address(14)), result.started());
        assertEquals(List.of(address(12), address(13), address(14)), launcher.spawned);
        assertEquals(List.of(line(address(11), "already running"), line(address(12), "started"), line(address(13), "started"), line(address(14), "started"),
                line(address(15), "already running")), lines());
        assertEquals(1, launcher.finalized.get());
    }

    @Test
    void theOutputIsInTheOrderOfTheHostfileWhateverOrderTheDaemonsComeUpIn() throws IOException
    {
        List<String> machines = List.of(address(12), address(13), address(14));
        Map<String, Long> delays = new HashMap<>();
        delays.put(address(12), 600L);
        delays.put(address(13), 50L);
        delays.put(address(14), 300L);

        FMPJBoot.Result result = launch(launcher(delays), machines, true);

        assertEquals(3, result.running());
        assertEquals(List.of(line(address(12), "started"), line(address(13), "started"), line(address(14), "started")), lines());
        // started is in the order of the hostfile too: it is what a command stops afterwards
        assertEquals(machines, result.started());
    }

    @Test
    void manyDaemonsAreWaitedForAtTheSameTime() throws IOException
    {
        List<String> machines = new ArrayList<>();
        Map<String, Long> delays = new HashMap<>();

        for(int i = 0; i < 128; i++)
        {
            machines.add(address(11 + i));
            delays.put(address(11 + i), 300L);
        }

        FakeLauncher launcher = launcher(delays);
        long taken = millis(() -> assertEquals(128, launch(launcher, machines, true).running()));

        // Waiting for them one after the other would take the sum of the times that each takes to come up
        assertTrue(taken < 3000, "took " + taken + " ms");
        assertEquals(128, launcher.spawned.size());
    }

    @Test
    void aDaemonThatIsUpIsNoticedSoonAfter() throws IOException
    {
        // With pauses that double (10, 20, 40, 80, 160, 250 ms) a daemon that is up after 330 ms was not asked until 560 ms
        List<Long> taken = new ArrayList<>();

        for(int i = 0; i < 3; i++)
        {
            String machine = address(20 + i);
            FakeLauncher launcher = launcher(delays(330, machine));
            taken.add(millis(() -> assertEquals(1, launch(launcher, List.of(machine), true).running())));
        }

        assertTrue(taken.stream().sorted().skip(1).findFirst().get() < 330 + 130, "took " + taken + " ms");
    }

    @Test
    void thePauseBetweenRoundsIsAPartOfTheTimeThatHasPassed()
    {
        assertEquals(10, FMPJBoot.pauseMillis(0));
        assertEquals(10, FMPJBoot.pauseMillis(50));
        assertEquals(80, FMPJBoot.pauseMillis(400));
        assertEquals(250, FMPJBoot.pauseMillis(2000));
        assertEquals(250, FMPJBoot.pauseMillis(60_000));
    }

    @Test
    void aDaemonThatNeverAnswersIsReportedAfterThreeWindowsWithTheHintOfTheLauncher() throws IOException
    {
        List<String> machines = List.of(address(12), address(13));
        FakeLauncher launcher = launcher(delays(50, address(12)));

        long taken = millis(() -> assertEquals(1, launch(launcher, machines, true).running()));

        assertEquals(line(address(13), "is not possible! (Timeout Exceeded. the hint of the fake launcher)"), lines().get(1));
        assertTrue(taken >= 3 * WINDOW_MILLIS - 50, "took " + taken + " ms");
        // The launcher is asked once at the end of each window
        assertEquals(3, launcher.failedCalls.get());
    }

    @Test
    void aLauncherThatSaysTheDaemonFailedEndsTheWaitForItAtTheFirstWindowAndSaysWhy() throws IOException
    {
        List<String> machines = List.of(address(12), address(13));
        FakeLauncher launcher = launcher(delays(50, address(12)), Map.of(address(13), "Permission denied"), true);

        long taken = millis(() -> assertEquals(1, launch(launcher, machines, true).running()));

        assertEquals(line(address(13), "is not possible! (Error: Permission denied)"), lines().get(1));
        assertTrue(taken < 3 * WINDOW_MILLIS, "took " + taken + " ms");
        assertEquals(1, launcher.failedCalls.get());
    }

    @Test
    void anUnknownHostIsReportedAndNotStarted() throws IOException
    {
        FakeLauncher launcher = launcher(Map.of());

        FMPJBoot.Result result = launch(launcher, List.of("no.such.host.invalid"), true);

        assertEquals(0, result.running());
        assertEquals(List.of(line("no.such.host.invalid", "is not possible! (Host no.such.host.invalid is unknown)")), lines());
        assertEquals(List.of(), launcher.spawned);
    }

    @Test
    void machinesThatDoNotAnswerDoNotHoldBackEachOtherOrTheOnesThatDo() throws IOException
    {
        // The silent machines make every question take the whole timeout, a second; asked one after the other they would take 32 s
        List<String> machines = new ArrayList<>();

        for(int i = 0; i < 8; i++)
        {
            sockets.add(new ServerSocket(port, 50, InetAddress.getByName(address(100 + i))));
            machines.add(address(100 + i));
        }

        machines.add(running(11));

        FakeLauncher launcher = launcher(Map.of());
        FMPJBoot.Result[] result = new FMPJBoot.Result[1];
        long taken = millis(() -> result[0] = launch(launcher, machines, true));

        assertEquals(1, result[0].running());
        assertEquals(9, lines().size());
        assertTrue(lines().stream().limit(8).allMatch(l -> l.contains("Timeout Exceeded")), lines().toString());
        assertEquals(line(address(11), "already running"), lines().get(8));
        // Four rounds of a second, the first to ask and three to wait; one by one, the first alone would take 8 s
        assertTrue(taken < 7000, "took " + taken + " ms");
    }

    @Test
    void aDaemonOfAnotherUserIsReportedAndNothingIsStartedInItsPlace() throws IOException
    {
        FakeLauncher launcher = launcher(Map.of());

        FMPJBoot.Result result = launch(launcher, List.of(ofAnotherUser(11)), true);

        assertEquals(0, result.running());
        assertEquals(1, lines().size());
        assertTrue(lines().get(0).startsWith(line(address(11), "is not possible! (")) && lines().get(0).contains("secret"), lines().toString());
        assertEquals(List.of(), launcher.spawned);
    }

    @Test
    void aDaemonThatComesUpBelongingToAnotherUserIsReportedAtOnceAndNotWaitedFor() throws IOException
    {
        usersOfOthers.add(address(12));
        FakeLauncher launcher = launcher(delays(50, address(12)));

        long taken = millis(() -> assertEquals(0, launch(launcher, List.of(address(12)), true).running()));

        assertTrue(lines().get(0).startsWith(line(address(12), "is not possible! (")) && lines().get(0).contains("secret"), lines().toString());
        assertTrue(taken < WINDOW_MILLIS, "took " + taken + " ms");
        assertEquals(0, launcher.failedCalls.get());
    }

    @Test
    void withTheManualMethodTheDaemonsThatAreNotRunningAreNamedAndNothingIsStarted() throws IOException
    {
        FakeLauncher launcher = launcher(delays(10, address(12)), Map.of(), false);

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, () -> launch(launcher, List.of(running(11), address(12), address(13)), true));

        assertTrue(e.getMessage().contains(address(12) + ", " + address(13)) && e.getMessage().contains("fmpjBootstrap=manual"), e.getMessage());
        assertEquals(List.of(), launcher.spawned);
    }

    @Test
    void withTheManualMethodDaemonsThatAreAllRunningAreFine() throws IOException
    {
        FMPJBoot.Result result = launch(launcher(Map.of(), Map.of(), false), List.of(running(11), running(12)), true);

        assertEquals(2, result.running());
        assertEquals(List.of(), result.started());
    }

    @Test
    void withTheDetailOffNothingIsPrintedButTheOutputIsKept() throws IOException
    {
        FMPJBoot.Result result = launch(launcher(delays(50, address(12))), List.of(running(11), address(12)), false);

        assertEquals(List.of(), lines());
        assertEquals(line(address(11), "already running") + "\n" + line(address(12), "started") + "\n", result.output());
    }

    @Test
    void aDaemonThatIsNotThereYetIsAskedForWithPausesAndNotInAHotLoop() throws IOException
    {
        // A node that closes every connection at once: each question is answered immediately with "nobody here"
        ServerSocket closing = new ServerSocket(port, 50, InetAddress.getByName(address(12)));
        sockets.add(closing);
        AtomicInteger asked = new AtomicInteger();
        Thread acceptor = new Thread(() ->
        {
            try
            {
                while(true)
                {
                    Socket socket = closing.accept();
                    asked.incrementAndGet();
                    socket.close();
                }
            }
            catch(IOException e)
            {
                // the test ended
            }
        }, "closing-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();

        // One question before launching, and then those of the wait, for three windows of 0.3 s
        launch(launcher(Map.of()), List.of(address(12)), true);

        // A loop without pauses asks thousands of times
        assertTrue(asked.get() <= 30, "asked " + asked.get() + " times");
        assertTrue(asked.get() >= 3, "asked " + asked.get() + " times");
    }
}
