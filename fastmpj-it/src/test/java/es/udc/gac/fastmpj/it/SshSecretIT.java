package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Hex;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.Secrets;
import es.udc.gac.fastmpj.it.harness.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * How the secret reaches a daemon that the bootstrap method "ssh" starts on another node: by the standard input of the
 * remote command, so that the node needs no copy of the secret file and the secret is never in a command line. The node is a
 * second installation without a secret file, and {@code ssh} is a stand-in earlier in the PATH that runs the remote command
 * on this machine in that installation, so these tests do not need a real ssh server.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class SshSecretIT
{
    @TempDir
    Path tmp;

    FastMpjHome client;
    FastMpjHome node;
    Path log;
    int port;
    Path hostfile;

    @BeforeEach
    void setUp() throws IOException
    {
        assumeTrue(!System.getProperty("os.name").toLowerCase().contains("windows"));

        client = FastMpjHome.extract(tmp, "client");
        node = FastMpjHome.extract(tmp, "node");
        port = Ports.free();
        client.setProperty("fmpjBootstrap", "ssh");
        client.setProperty("fmpjDaemonPort", String.valueOf(port));
        client.setProperty("fmpjDaemonTimeout", "3");

        // The node has no secret: its configuration points at a file that does not exist, and it is the only one that it can look at
        node.setProperty("fmpjSecretFile", node.scratchDir().resolve("no-secret-here").toString());
        node.setProperty("fmpjDaemonTimeout", "3");

        log = tmp.resolve("ssh.log");
        hostfile = client.writeHostfile("localhost");
    }

    @AfterEach
    void cleanUp()
    {
        client.close();
        node.close();
    }

    /** A stand-in for ssh: the remote command runs here, in the installation of the node, with the standard input that ssh was given (or with none). */
    private Map<String, String> fakeSsh(boolean forwardStandardInput) throws IOException
    {
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Path ssh = bin.resolve("ssh");
        Files.writeString(ssh, "#!/bin/sh\n"
                + "if [ \"$1\" = \"-V\" ]; then echo 'fake ssh'; exit 0; fi\n"
                + "host=$1; shift\n"
                + "cmd=$(printf '%s' \"$*\" | sed \"s#" + client.path() + "#" + node.path() + "#g\")\n"
                + "printf '%s: %s\\n' \"$host\" \"$cmd\" >> '" + log + "'\n"
                // Like ssh, it ends when the remote command has closed its output, and not when the shell that started it has ended
                + (forwardStandardInput ? "sh -c \"$cmd\" 2>&1 | cat\n" : "sh -c \"$cmd\" < /dev/null 2>&1 | cat\n"));
        assertTrue(ssh.toFile().setExecutable(true));

        return Map.of("PATH", bin + ":" + System.getenv("PATH"));
    }

    private Result boot(Map<String, String> env)
    {
        return client.startIn(client.scratchDir(), env, "fmpjdboot", "-hostfile", hostfile.toString(), "-port", String.valueOf(port)).await(Duration.ofSeconds(60));
    }

    @Test
    void aDaemonStartedBySshGetsTheSecretByItsStandardInputAndNeedsNoFileOnItsNode() throws IOException
    {
        Result result = boot(fakeSsh(true));

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("localhost: Starting fmpjd in port " + port + "...started"), result.toString());
        assertEquals(1, node.daemons().size(), "the daemon of the node is not running");

        Result scan = client.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "localhost", "-port", String.valueOf(port));

        assertEquals(0, scan.exitCode(), "the daemon that got the secret from ssh does not accept the client that has it in a file\n" + scan);
        assertFalse(Files.exists(node.scratchDir().resolve("no-secret-here")), "the daemon wrote the secret that it got by its standard input");
    }

    @Test
    void theSecretIsNotInTheCommandThatSshRunsNorInTheLogOfTheCommands() throws IOException
    {
        client.setProperty("fmpjLogLevel", "debug");
        String hex = Hex.format(Secrets.read(client.secretFile()));

        boot(fakeSsh(true));

        String command = Files.readString(log);
        assertTrue(command.contains("--secret-stdin"), command);
        assertFalse(command.contains(hex), "the secret is in the command line of ssh: " + command);

        for(String name : FastMpjHome.files(client.logsDir()))
            assertFalse(Files.readString(client.logsDir().resolve(name)).contains(hex), "the secret reached the log " + name);

        List<String> leaks = ProcessHandle.allProcesses().map(p -> p.info().commandLine().orElse("")).filter(c -> c.contains(hex)).collect(Collectors.toList());
        assertTrue(leaks.isEmpty(), "the secret is in the command line of: " + leaks);
    }

    @Test
    void ifSshDoesNotPassTheStandardInputTheDaemonSaysWhyItDidNotStart() throws IOException
    {
        Result result = boot(fakeSsh(false));

        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("standard input"), "the reason of the failure should reach the user\n" + result);
        assertTrue(Wait.until(Duration.ofSeconds(10), () -> node.daemons().isEmpty()), "a daemon is running without a secret");
    }

    @Test
    void aJobWithTheBootstrapSshStartsTheDaemonsAndStopsThemAfterwards() throws IOException
    {
        Result result = client.startIn(client.scratchDir(), fakeSsh(true), "fmpjrun", "-np", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport",
                String.valueOf(Ports.freeRange(2)), "-class", "es.udc.gac.fastmpj.examples.HelloWorld").await(Duration.ofSeconds(90));

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(2, result.count("Hello World from"), result.toString());
        assertTrue(Wait.until(Duration.ofSeconds(15), () -> node.daemons().isEmpty()), "the daemon that the job started was not stopped");
    }
}
