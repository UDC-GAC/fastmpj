package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code fmpjdboot}: what it says for every machine of the hostfile when the daemon is already running, cannot be started, refuses
 * this user or does not answer. Starting daemons with ssh is tested with an {@code ssh} that is a script, so that nothing needs
 * a real ssh server here (SshBootstrapIT runs against a real one when there is one).
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonBootIT
{
    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    private static final String DAEMON_OUTPUT = "daemon.out";
    private static final int TAIL_LINES = 60;

    int port;
    static int copies = 0;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
        fastmpj.setProperty("fmpjBootstrap", "manual");
        fastmpj.setProperty("fmpjDaemonTimeout", "3");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @AfterEach
    void killLeftovers()
    {
        fastmpj.killAll();
    }

    private void useFreePort(FastMpjHome... homes)
    {
        port = Ports.free();

        for(FastMpjHome home : homes)
            home.setProperty("fmpjDaemonPort", String.valueOf(port));
    }

    private Result scan(FastMpjHome home)
    {
        return home.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(port));
    }

    private void startDaemon(FastMpjHome home)
    {
        home.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(home).contains("fmpjd running on port")), "the daemon did not start on port " + port);
    }

    private Result boot(FastMpjHome home, String... hosts)
    {
        return home.run(Duration.ofSeconds(60), "fmpjdboot", "-hostfile", home.writeHostfile(hosts).toString());
    }

    /** A copy whose fake ssh starts, on the port, the daemon of its own installation (the script is null) or runs the script. */
    private FastMpjHome withSsh(String script, int port) throws IOException
    {
        FastMpjHome node = withSsh("exit 0");

        node.setProperty("fmpjDaemonPort", String.valueOf(port));
        Files.writeString(node.scratchDir().resolve("fake-ssh").resolve("ssh"), "#!/bin/sh\nif [ \"$1\" = \"-V\" ]; then echo OpenSSH_fake >&2; exit 0; fi\n"
                + (script != null ? script : startsTheDaemonOf(node, port)) + "\n");

        return node;
    }

    /** A copy of the installation that starts its daemons with the ssh of {@code script}, a shell script that stands for it. */
    private FastMpjHome withSsh(String script) throws IOException
    {
        FastMpjHome node = FastMpjHome.extract(tmp, "ssh-" + (copies++));
        node.setProperty("fmpjBootstrap", "ssh");
        node.setProperty("fmpjDaemonTimeout", "3");

        Path bin = Files.createDirectories(node.scratchDir().resolve("fake-ssh"));
        Path ssh = bin.resolve("ssh");

        // ssh -V is how the runtime knows that ssh can be used
        Files.writeString(ssh, "#!/bin/sh\nif [ \"$1\" = \"-V\" ]; then echo OpenSSH_fake >&2; exit 0; fi\n" + script + "\n");
        Files.setPosixFilePermissions(ssh, PosixFilePermissions.fromString("rwxr-xr-x"));

        return node;
    }

    private Result bootWithSsh(FastMpjHome node, String... hosts)
    {
        String path = node.scratchDir().resolve("fake-ssh") + java.io.File.pathSeparator + System.getenv("PATH");

        return node.startIn(tmp, Map.of("PATH", path), "fmpjdboot", "-hostfile", node.writeHostfile(hosts).toString()).await(Duration.ofSeconds(60));
    }

    @Test
    void theManualBootstrapCannotStartADaemon()
    {
        useFreePort(fastmpj);

        Result result = boot(fastmpj, "localhost");

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("No FastMPJ daemon is listening on port " + port + " of localhost."), result.toString());
        assertTrue(result.contains("fmpjBootstrap=manual"), "it says why FastMPJ does not start it\n" + result);
        assertFalse(result.contains("\tat "), "no stack trace\n" + result);
    }

    @Test
    void theManualBootstrapNamesEveryNodeWhoseDaemonIsMissing()
    {
        // The daemon of another copy listens on 127.0.0.1 only: the other two nodes (the loopback address answers on every 127.x.y.z) have no daemon
        FastMpjHome node = FastMpjHome.extract(tmp, "manual-" + (copies++));

        try
        {
            node.setProperty("fmpjSecretFile", fastmpj.secretFile().toString());
            node.setProperty("fmpjDaemonBind", "127.0.0.1");
            useFreePort(fastmpj, node);
            node.start("fmpjd");

            assertTrue(Wait.until(Duration.ofSeconds(15), () -> fastmpj.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "127.0.0.1", "-port", String.valueOf(port)).contains("fmpjd running on port")),
                    "the daemon did not start on port " + port);

            Result result = boot(fastmpj, "127.0.0.1", "127.0.0.2", "127.0.0.3");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("No FastMPJ daemon is listening on port " + port + " of 127.0.0.2, 127.0.0.3."), result.toString());
            assertFalse(result.contains("127.0.0.1"), "the node whose daemon runs is not named\n" + result);
        }
        finally
        {
            node.killAll();
        }
    }

    @Test
    void aDaemonThatIsRunningIsNotStartedAgain()
    {
        useFreePort(fastmpj);
        startDaemon(fastmpj);

        Result result = boot(fastmpj, "localhost");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("localhost: Starting fmpjd in port " + port + "...already running"), result.toString());
        assertTrue(result.contains("Running <1> daemons of <1>"), result.toString());
        assertEquals(1, fastmpj.daemons().size());
    }

    @Test
    void anUnknownHostIsReportedAndTheOthersAreStillChecked()
    {
        useFreePort(fastmpj);
        startDaemon(fastmpj);

        Result result = boot(fastmpj, "localhost", "no-such-host.invalid");

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("already running"), result.toString());
        assertTrue(result.contains("no-such-host.invalid: Starting fmpjd in port " + port + "...is not possible! (Host no-such-host.invalid is unknown)"), result.toString());
        assertTrue(result.contains("Running <1> daemons of <2>"), result.toString());
    }

    @Test
    void aDaemonThatRefusesThisUserIsReportedWithItsReason() throws IOException
    {
        FastMpjHome remote = FastMpjHome.extract(tmp, "node-" + (copies++));

        try(remote)
        {
            remote.setProperty("fmpjBootstrap", "manual");
            remote.setProperty("fmpjDaemonTimeout", "3");
            useFreePort(fastmpj, remote);
            startDaemon(remote);

            // The installation of the client has another secret
            Result result = boot(fastmpj, "localhost");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("is not possible!"), result.toString());
            assertTrue(result.contains("secret"), "the reason has to point at the secret\n" + result);
            assertTrue(result.contains("Running <0> daemons of <1>"), result.toString());
        }
    }

    @Test
    void aSshThatFailsIsReportedWithWhatItPrinted() throws IOException
    {
        try(FastMpjHome node = withSsh("echo \"fake ssh: connect to host $1 port 22: Connection refused\"\nexit 255"))
        {
            useFreePort(node);

            Result result = bootWithSsh(node, "localhost", "127.0.0.1");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("localhost: Starting fmpjd in port " + port + "...is not possible! (Error: fake ssh: connect to host localhost port 22: Connection refused)"), result.toString());
            assertTrue(result.contains("127.0.0.1: Starting fmpjd in port " + port + "...is not possible! (Error: fake ssh: connect to host 127.0.0.1 port 22: Connection refused)"), result.toString());
            assertTrue(result.contains("Running <0> daemons of <2>"), result.toString());
        }
    }

    @Test
    void aSshThatSucceedsButStartsNothingTimesOut() throws IOException
    {
        try(FastMpjHome node = withSsh("exit 0"))
        {
            useFreePort(node);

            Result result = bootWithSsh(node, "localhost");

            // The command ended without error and no daemon answers: nobody can say why
            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("is not possible!"), result.toString());
            assertTrue(result.contains("Running <0> daemons of <1>"), result.toString());
        }
    }

    @Test
    void aSshThatNeverEndsTimesOut() throws IOException
    {
        try(FastMpjHome node = withSsh("exec sleep 120"))
        {
            useFreePort(node);

            Result result = bootWithSsh(node, "localhost");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("localhost: Starting fmpjd in port " + port + "...is not possible! (Timeout Exceeded. Unknown error)"), result.toString());
            assertTrue(result.elapsed().compareTo(Duration.ofSeconds(8)) >= 0, "the three waits of 3 s each: " + result.elapsed());
        }
    }

    /** The command of a fake ssh that starts the daemon of an installation, as the real one would on the other machine. */
    private static String startsTheDaemonOf(FastMpjHome machine, int port)
    {
        return "FMPJ_HOME='" + machine.path() + "' exec '" + machine.path().resolve("bin").resolve("fmpjd") + "' -p " + port + " >/dev/null 2>&1 </dev/null";
    }

    @Test
    void aDaemonThatSshStartsIsReportedAsStarted() throws IOException
    {
        int free = Ports.free();

        try(FastMpjHome node = withSsh(null, free))
        {
            Result result = bootWithSsh(node, "localhost");

            assertEquals(0, result.exitCode(), result.toString());
            assertTrue(result.contains("localhost: Starting fmpjd in port " + free + "...started"), result.toString());
            assertTrue(result.contains("Running <1> daemons of <1>"), result.toString());
            assertEquals(1, node.daemons().size());
        }
    }

    @Test
    void fmpjrunStopsTheDaemonsThatItStartedAndOnlyThose() throws IOException
    {
        int free = Ports.free();

        try(FastMpjHome node = withSsh(null, free))
        {
            String path = node.scratchDir().resolve("fake-ssh") + java.io.File.pathSeparator + System.getenv("PATH");
            Result result = node.startIn(tmp, Map.of("PATH", path), "fmpjrun", "-np", "2", "-hostfile", node.writeHostfile("localhost").toString(), "-dev", "niodev",
                    "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld").await(Duration.ofSeconds(90));

            assertEquals(2, result.count("Hello World from"), result.toString());
            assertTrue(result.contains("Running <1> daemons of <1>"), result.toString());
            assertTrue(result.contains("Stopped <1> daemons of <1>"), result.toString());
            assertTrue(Wait.until(Duration.ofSeconds(10), () -> node.daemons().isEmpty()), "the daemon that fmpjrun started is still running");
        }
    }

    @Test
    void aDaemonThatSshStartsButRefusesThisUserIsReported() throws IOException
    {
        int free = Ports.free();
        FastMpjHome remote = FastMpjHome.extract(tmp, "node-" + (copies++));

        try(remote; FastMpjHome node = withSsh(startsTheDaemonOf(remote, free), free))
        {
            remote.setProperty("fmpjBootstrap", "manual");

            Result result = bootWithSsh(node, "localhost");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("localhost: Starting fmpjd in port " + free + "...is not possible!"), result.toString());
            assertTrue(result.contains("secret"), "the reason has to point at the secret\n" + result);
            assertTrue(result.contains("Running <0> daemons of <1>"), result.toString());
        }
    }

    /** A copy whose fake ssh runs, on this machine, the command that the runtime gives it, with the port of the daemon changed if {@code listensOn} is not 0. */
    @ParameterizedTest
    @ValueSource(strings = {"sh", "bash", "zsh", "csh", "tcsh", "fish"})
    void theDaemonStartsWhateverTheLoginShellIs(String loginShell) throws IOException
    {
        assumeTrue(Stream.of("/bin", "/usr/bin").anyMatch(bin -> Files.isExecutable(Path.of(bin, loginShell))), loginShell + " is not installed");

        int free = Ports.free();

        try(FastMpjHome node = withSshThatRunsTheCommand(free, 0, loginShell))
        {
            node.setProperty("fmpjDaemonClaimTimeout", "12");

            Result result = bootWithSsh(node, "localhost");

            assertEquals(0, result.exitCode(), () -> result + daemonDiagnostics(node, free));
            assertTrue(result.contains("localhost: Starting fmpjd in port " + free + "...started"), () -> result + daemonDiagnostics(node, free));
        }
    }

    private FastMpjHome withSshThatRunsTheCommand(int port, int listensOn) throws IOException
    {
        return withSshThatRunsTheCommand(port, listensOn, "sh");
    }

    /* As sshd, which gives the command to the login shell of the user */
    private FastMpjHome withSshThatRunsTheCommand(int port, int listensOn, String loginShell) throws IOException
    {
        String change = listensOn == 0 ? "" : "last=$(printf '%s' \"$last\" | sed 's/ -p " + port + " / -p " + listensOn + " /')\n";
        FastMpjHome node = withSsh("exit 0");

        // What the daemon prints is kept, because ssh would send it to a command that does not read it: a test that fails needs it (see daemonDiagnostics)
        Files.writeString(node.scratchDir().resolve("fake-ssh").resolve("ssh"), "#!/bin/sh\nif [ \"$1\" = \"-V\" ]; then echo OpenSSH_fake >&2; exit 0; fi\n"
                + "for last; do :; done\n" + change + "exec " + loginShell + " -c \"$last\" >>'" + node.scratchDir().resolve(DAEMON_OUTPUT) + "' 2>&1\n");
        node.setProperty("fmpjDaemonPort", String.valueOf(port));

        return node;
    }

    /**
     * What a failed assertion needs to say why the daemon of {@link #withSshThatRunsTheCommand} did not answer: what it printed, its logs, and
     * whether anything listens on its port or on the one that it was told to use.
     */
    private static String daemonDiagnostics(FastMpjHome node, int... ports)
    {
        StringBuilder text = new StringBuilder("\n--- daemon diagnostics ---");

        for(int port : ports)
            text.append("\nlistening on ").append(port).append(": ").append(listening(port));

        text.append("\ndaemons running: ").append(node.daemons().size());
        text.append(tail("output of the daemon", node.scratchDir().resolve(DAEMON_OUTPUT)));

        for(String log : FastMpjHome.files(node.logsDir()))
            text.append(tail("log " + log, node.logsDir().resolve(log)));

        // JUnit writes its own text right after the message
        return text.append('\n').toString();
    }

    /** The last lines of a file, headed by what it is; a file that cannot be read says so, because this is called while a test fails. */
    private static String tail(String what, Path file)
    {
        try
        {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            List<String> last = lines.subList(Math.max(0, lines.size() - TAIL_LINES), lines.size());

            return "\n[" + what + ": " + lines.size() + " lines" + (last.size() < lines.size() ? ", the last " + last.size() : "") + "]\n" + String.join("\n", last);
        }
        catch(IOException | RuntimeException e)
        {
            return "\n[" + what + ": cannot be read: " + e + "]";
        }
    }

    private static boolean listening(int port)
    {
        try(java.net.Socket socket = new java.net.Socket())
        {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", port), 500);
            return true;
        }
        catch(IOException e)
        {
            return false;
        }
    }

    @Test
    void aDaemonThatSshStartedAndCannotBeReachedStopsItself() throws IOException
    {
        int free = Ports.free();
        int elsewhere = Ports.free();

        // The daemon listens where the command cannot find it, as it would behind a firewall
        try(FastMpjHome node = withSshThatRunsTheCommand(free, elsewhere))
        {
            node.setProperty("fmpjDaemonClaimTimeout", "12");

            Result result = bootWithSsh(node, "localhost");

            assertEquals(1, result.exitCode(), () -> result + daemonDiagnostics(node, free, elsewhere));
            assertTrue(result.contains("localhost: Starting fmpjd in port " + free + "...is not possible!"), () -> result + daemonDiagnostics(node, free, elsewhere));
            assertTrue(listening(elsewhere), () -> "the daemon was started, and the command that started it gave up before the daemon did\n" + result + daemonDiagnostics(node, free, elsewhere));
            assertTrue(Wait.until(Duration.ofSeconds(25), () -> !listening(elsewhere)), () -> "the daemon that nobody could reach is still running\n" + result + daemonDiagnostics(node, free, elsewhere));
        }
    }

    @Test
    void aDaemonThatSshStartedAndThatTheCommandReachedIsNotGivenUp() throws IOException
    {
        int free = Ports.free();

        try(FastMpjHome node = withSshThatRunsTheCommand(free, 0))
        {
            node.setProperty("fmpjDaemonClaimTimeout", "3");

            Result result = bootWithSsh(node, "localhost");

            assertEquals(0, result.exitCode(), () -> result + daemonDiagnostics(node, free));
            assertTrue(result.contains("localhost: Starting fmpjd in port " + free + "...started"), () -> result + daemonDiagnostics(node, free));

            // It was checked by the command that started it, which is the client that it waited for: three seconds later it is still there
            assertFalse(Wait.until(Duration.ofSeconds(7), () -> !listening(free)), () -> "the daemon was given up though the command had reached it" + daemonDiagnostics(node, free));
            assertEquals(1, node.daemons().size(), () -> daemonDiagnostics(node, free));
        }
    }
}
