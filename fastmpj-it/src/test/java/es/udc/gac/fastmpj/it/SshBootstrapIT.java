package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The bootstrap method "ssh": the runtime starts the daemons on the machines of the hostfile with ssh, so these
 * tests need a password-less {@code ssh localhost} (the rest of the tests do not need it and are skipped without it).
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class SshBootstrapIT
{
    @TempDir
    static Path tmp;

    FastMpjHome fastmpj;

    @BeforeAll
    static void needsSsh()
    {
        assumeTrue(sshToLocalhostWorks(), "ssh to localhost does not work without a password");
    }

    @AfterEach
    void cleanUp()
    {
        if(fastmpj != null)
            fastmpj.close();
    }

    private static boolean sshToLocalhostWorks()
    {
        try
        {
            Process ssh = new ProcessBuilder("ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=5", "localhost", "true").redirectErrorStream(true).start();
            ssh.getInputStream().readAllBytes();
            return ssh.waitFor(20, TimeUnit.SECONDS) && ssh.exitValue() == 0;
        }
        catch(IOException e)
        {
            return false;
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** A copy of the distribution that starts its daemons with ssh, on a free port. */
    private Path setUp(String directoryName) throws IOException
    {
        Path parent = java.nio.file.Files.createTempDirectory(tmp, "ssh");
        fastmpj = FastMpjHome.extract(parent, directoryName);
        fastmpj.setProperty("fmpjBootstrap", "ssh");
        fastmpj.setProperty("fmpjDaemonPort", String.valueOf(Ports.free()));
        return fastmpj.writeHostfile("localhost");
    }

    @Test
    void fmpjrunStartsItsDaemonsAndStopsThem() throws IOException
    {
        Path hostfile = setUp("fastmpj");

        Result result = fastmpj.run(Duration.ofSeconds(90), "fmpjrun", "-np", "4", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(4)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(4, result.count("Hello World from"), result.toString());
        assertTrue(result.contains("Stopped <1> daemons of <1>"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "the daemon is still running");
    }

    @Test
    void fmpjrunStopsOnlyTheDaemonsThatItStarted() throws IOException
    {
        Path hostfile = setUp("fastmpj");

        // Somebody else (fmpjdboot) has started the daemon, so it is not for fmpjrun to stop it
        Result boot = fastmpj.run(Duration.ofSeconds(60), "fmpjdboot", "-hostfile", hostfile.toString());
        assertTrue(boot.contains("Running <1> daemons of <1>"), boot.toString());

        Result job = fastmpj.run(Duration.ofSeconds(90), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertEquals(2, job.count("Hello World from"), job.toString());

        Wait.until(Duration.ofSeconds(5), () -> fastmpj.daemons().isEmpty());
        assertEquals(1, fastmpj.daemons().size(), "fmpjrun stopped a daemon that it did not start\n" + job);
    }

    @Test
    void ifADaemonDoesNotStartFmpjrunStopsTheOthersAndFails() throws IOException
    {
        setUp("fastmpj");
        Path hostfile = fastmpj.writeHostfile("localhost", "no-such-host.invalid");

        Result result = fastmpj.run(Duration.ofSeconds(90), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertNotEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("there was a problem starting the daemons"), result.toString());
        assertEquals(0, result.count("Hello World from"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "the daemon that did start is still running");
    }

    /* The node that no process runs on does not exist: it only matters if its daemon is started */
    @Test
    void fmpjrunStartsNoDaemonInANodeThatTheJobDoesNotUse() throws IOException
    {
        setUp("fastmpj");
        Path hostfile = fastmpj.writeHostfile("localhost:2", "no-such-host.invalid");

        Result result = fastmpj.run(Duration.ofSeconds(90), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(2, result.count("Hello World from"), result.toString());
        assertTrue(result.contains("Running <1> daemons of <1>"), result.toString());
        assertTrue(result.contains("Stopped <1> daemons of <1>"), result.toString());
    }

    @Test
    void theDaemonsSurviveTheEndOfTheSshSession() throws IOException
    {
        Path hostfile = setUp("fastmpj");

        Result boot = fastmpj.run(Duration.ofSeconds(60), "fmpjdboot", "-hostfile", hostfile.toString());
        assertTrue(boot.contains("Running <1> daemons of <1>"), boot.toString());

        // fmpjdboot has returned, so the ssh session that started the daemon is over
        assertEquals(1, fastmpj.daemons().size(), "the daemon died with the session");

        Result job = fastmpj.run(Duration.ofSeconds(60), "fmpjexec", "-np", "4", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(4)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
        assertEquals(4, job.count("Hello World from"), job.toString());

        Result stop = fastmpj.run(Duration.ofSeconds(60), "fmpjdallexit", "-hostfile", hostfile.toString());
        assertTrue(stop.contains("Stopped <1> daemons of <1>"), stop.toString());
    }

    @Test
    void aHomeWhoseNameHasSpacesAndQuotesWorks() throws IOException
    {
        // The remote shell parsed the paths that the runtime gave it: spaces and quotes broke the start of the daemons
        Path hostfile = setUp("fast mpj's home");

        Result result = fastmpj.run(Duration.ofSeconds(90), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                "-dport", String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.count("Hello World from"), result.toString());
    }
}
