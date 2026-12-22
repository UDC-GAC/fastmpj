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
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.FakeServer;
import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Hex;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Running;
import es.udc.gac.fastmpj.it.harness.Secrets;
import es.udc.gac.fastmpj.it.harness.TestApps;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shared secret of the daemons: where it is, who creates it, who refuses it, and what a client does
 * with a daemon that cannot prove that it knows it. The commands of a copy share the secret file that the harness
 * writes for it (the property {@code fmpjSecretFile}), so that nothing here touches the home of whoever runs the tests.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonAuthIT
{
    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static Path hostfile;
    static int copies = 0;

    int port;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
        fastmpj.setProperty("fmpjBootstrap", "manual");
        fastmpj.setProperty("fmpjDaemonTimeout", "3");
        hostfile = fastmpj.writeHostfile("localhost");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @AfterEach
    void killLeftovers() throws IOException
    {
        fastmpj.killAll();
        // What a test did to the secret is not for the next one
        Secrets.create(fastmpj.secretFile());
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

    /** A second installation, as the one of another node: it has a secret of its own. */
    private FastMpjHome anotherNode()
    {
        FastMpjHome node = FastMpjHome.extract(tmp, "node-" + (copies++));
        node.setProperty("fmpjBootstrap", "manual");
        node.setProperty("fmpjDaemonTimeout", "3");
        return node;
    }

    @Test
    void theDaemonCreatesTheSecretWhenThereIsNoneAndOnlyItsOwnerCanReadIt() throws IOException
    {
        Files.delete(fastmpj.secretFile());
        useFreePort(fastmpj);

        fastmpj.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15), () -> Files.exists(fastmpj.secretFile())), "the daemon did not create the secret");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(fastmpj.secretFile())),
                "the secret has to be readable by its owner only from the moment it exists");
        assertTrue(Pattern.matches("[0-9a-f]{64}\\s*", Files.readString(fastmpj.secretFile())), "the secret is 32 bytes in hexadecimal");
        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(fastmpj).contains("fmpjd running on port")),
                "the commands of the same installation cannot talk to the daemon that created the secret");
    }

    @Test
    void aClientCreatesTheSecretToo() throws IOException
    {
        // There is no daemon, so the answer is that none is running; but a client that needs credentials makes them
        Files.delete(fastmpj.secretFile());
        useFreePort(fastmpj);

        Result result = scan(fastmpj);

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(Files.exists(fastmpj.secretFile()), "the client did not create the secret");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(fastmpj.secretFile())));
    }

    @Test
    void aSecretThatOthersCanReadIsNotUsed() throws IOException
    {
        useFreePort(fastmpj);
        Files.setPosixFilePermissions(fastmpj.secretFile(), PosixFilePermissions.fromString("rw-r--r--"));

        Running daemon = fastmpj.start("fmpjd");
        Result scan = scan(fastmpj);

        assertTrue(daemon.awaitOutput("chmod 600", Duration.ofSeconds(15)), "the daemon does not say how to fix it\n" + daemon.output());
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> fastmpj.daemons().isEmpty()), "a daemon is running with a secret that everybody can read");
        assertEquals(3, scan.exitCode(), scan.toString());
        assertTrue(scan.contains("chmod 600") && scan.contains(fastmpj.secretFile().toString()), "the client has to say which file and how to fix it\n" + scan);
    }

    @Test
    void aSecretThatIsNotThirtyTwoBytesInHexadecimalIsNotUsed() throws IOException
    {
        useFreePort(fastmpj);
        Files.writeString(fastmpj.secretFile(), "not a secret\n");
        Files.setPosixFilePermissions(fastmpj.secretFile(), PosixFilePermissions.fromString("rw-------"));

        Result result = scan(fastmpj);

        assertEquals(3, result.exitCode(), result.toString());
        assertTrue(result.contains(fastmpj.secretFile().toString()), "the message has to name the file\n" + result);
        assertTrue(result.contains("secret"), result.toString());
    }

    @Test
    void aDaemonWithAnotherSecretRefusesTheClientAndSaysSo()
    {
        try(FastMpjHome remote = anotherNode())
        {
            useFreePort(fastmpj, remote);
            remote.start("fmpjd");

            // The daemon is up when a client that has its secret gets an answer; the two secrets differ
            assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(remote).contains("fmpjd running on port")), "the daemon did not start");

            Result result = scan(fastmpj);

            assertEquals(3, result.exitCode(), result.toString());
            assertTrue(result.contains("secret"), "the message has to point at the secret\n" + result);
            assertTrue(result.contains("rejected") || result.contains("refused"), result.toString());
            assertFalse(result.contains("fmpjd running on port"), result.toString());
        }
    }

    @Test
    void aJobDoesNotStartThroughADaemonWithAnotherSecret()
    {
        try(FastMpjHome remote = anotherNode())
        {
            useFreePort(fastmpj, remote);
            remote.start("fmpjd");
            assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(remote).contains("fmpjd running on port")), "the daemon did not start");

            Result result = fastmpj.run(Duration.ofSeconds(60), "fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                    "-dport", String.valueOf(Ports.freeRange(2)), "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE, "quick");

            assertFalse(result.timedOut(), result.toString());
            assertEquals(1, result.exitCode(), result.toString());
            assertEquals(0, result.count("quick "), "the job ran in a daemon that did not accept the client\n" + result);
            assertTrue(result.contains("secret"), result.toString());
            assertTrue(remote.ranks().isEmpty());
        }
    }

    /**
     * The client checks the proof of the daemon before it sends anything else, so a program that is not the daemon of the
     * user cannot collect the command line or the environment of a job ({@code -env} is where the secrets of the user go).
     */
    @Test
    void aClientSendsNothingToADaemonThatCannotProveItself()
    {
        try(FakeServer fake = FakeServer.start(FakeServer.Behavior.WRONG_PROOF))
        {
            port = fake.port();
            fastmpj.setProperty("fmpjDaemonPort", String.valueOf(port));

            Result result = fastmpj.run(Duration.ofSeconds(30), "fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev",
                    "-dport", String.valueOf(Ports.freeRange(2)), "-env", "TOKEN=top-secret-value", "-cp", TestApps.classes().toString(),
                    "-class", TestApps.PROBE, "quick");

            assertFalse(result.timedOut(), result.toString());
            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("secret"), "the message has to say that the daemon could not prove that it knows the secret\n" + result);

            byte[] received = fake.received();

            assertEquals(22, received.length, "after the first message the client sent " + (received.length - 22) + " bytes to a daemon that failed the proof");
            assertFalse(new String(received, StandardCharsets.ISO_8859_1).contains("top-secret-value"));
        }
    }

    @Test
    void theSecretIsNotInTheCommandLineOfAnyProcess() throws IOException
    {
        useFreePort(fastmpj);
        fastmpj.start("fmpjd");
        assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(fastmpj).contains("fmpjd running on port")), "the daemon did not start");

        String hex = Hex.format(Secrets.read(fastmpj.secretFile()));
        Running job = fastmpj.start("fmpjexec", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport",
                String.valueOf(Ports.freeRange(2)), "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE, "sleep", "5");
        assertTrue(job.awaitOutput("start 1", Duration.ofSeconds(30)), "the job did not start\n" + job.output());

        List<String> leaks = ProcessHandle.allProcesses().map(p -> p.info().commandLine().orElse("")).filter(c -> c.contains(hex)).collect(Collectors.toList());

        assertTrue(leaks.isEmpty(), "the secret is in the command line of: " + leaks);
        assertEquals(0, job.await(Duration.ofSeconds(60)).exitCode());
    }

    @Test
    void aDaemonCanTakeTheSecretFromItsStandardInputWithoutAFile() throws IOException
    {
        try(FastMpjHome remote = anotherNode())
        {
            useFreePort(fastmpj, remote);
            Path absent = remote.scratchDir().resolve("no-secret-here");
            remote.setProperty("fmpjSecretFile", absent.toString());
            String hex = Hex.format(Secrets.read(fastmpj.secretFile()));

            Running daemon = remote.startWithInput(remote.scratchDir(), Map.of(), hex + "\n", "fmpjd", "--secret-stdin");

            assertTrue(Wait.until(Duration.ofSeconds(15), () -> scan(fastmpj).contains("fmpjd running on port")),
                    "the client cannot talk to a daemon that got the secret by its standard input\n" + daemon.output());
            assertFalse(Files.exists(absent), "the daemon wrote a file with the secret that it received by the standard input");
        }
    }

    @Test
    void aDaemonThatIsToTakeTheSecretFromItsStandardInputDoesNotStartWithoutIt() throws IOException
    {
        try(FastMpjHome remote = anotherNode())
        {
            useFreePort(remote);
            remote.setProperty("fmpjSecretFile", remote.scratchDir().resolve("no-secret-here").toString());

            Running daemon = remote.startWithInput(remote.scratchDir(), Map.of(), "", "fmpjd", "--secret-stdin");

            assertTrue(daemon.awaitOutput("standard input", Duration.ofSeconds(15)), "no explanation of why it did not start\n" + daemon.output());
            assertTrue(Wait.until(Duration.ofSeconds(10), () -> remote.daemons().isEmpty()), "a daemon is running without a secret");
        }
    }
}
