package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * CPU binding when the ranks are started by a daemon, which is how a job on several nodes runs: the starter then works in the
 * daemon, whose standard error nobody reads, so what it has to tell the user has to travel with the output of the ranks. The
 * node is an installation of its own whose jhwloc library is missing, as a node where libhwloc cannot be found is for the daemon.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class DaemonCpuBindingIT
{
    private static final String ERROR = "-cpu-bind core was requested but the hwloc topology could not be obtained";

    @TempDir
    static Path tmp;

    static FastMpjHome client;
    static FastMpjHome node;
    static FastMpjHome nodeWithJhwloc;
    static Path hostfile;

    int port;

    @BeforeAll
    static void extract() throws IOException
    {
        client = FastMpjHome.extract(tmp, "client");
        client.setProperty("fmpjBootstrap", "manual");
        client.setProperty("fmpjDaemonTimeout", "3");
        client.setProperty("fmpjHeartbeatInterval", "1");
        hostfile = client.writeHostfile("127.0.0.1");

        node = node("node");
        Files.deleteIfExists(node.path().resolve("lib").resolve(FastMpjHome.JHWLOC_LIBRARY));
        nodeWithJhwloc = node("node-with-jhwloc");
    }

    /** An installation that is a node: it shares the secret of the client, as the nodes of a cluster share the home of the user. */
    private static FastMpjHome node(String name)
    {
        FastMpjHome home = FastMpjHome.extract(tmp, name);
        home.setProperty("fmpjSecretFile", client.secretFile().toString());
        home.setProperty("fmpjHeartbeatInterval", "1");
        return home;
    }

    @AfterAll
    static void cleanUp()
    {
        client.close();
        node.close();
        nodeWithJhwloc.close();
    }

    @AfterEach
    void killLeftovers()
    {
        client.killAll();
        node.killAll();
        nodeWithJhwloc.killAll();
    }

    private void startDaemon()
    {
        startDaemon(node);
    }

    private void startDaemon(FastMpjHome home)
    {
        port = Ports.free();
        client.setProperty("fmpjDaemonPort", String.valueOf(port));
        home.setProperty("fmpjDaemonPort", String.valueOf(port));
        home.setProperty("fmpjDaemonBind", "127.0.0.1");
        home.start("fmpjd");

        assertTrue(Wait.until(Duration.ofSeconds(15),
                () -> client.run(Duration.ofSeconds(20), "fmpjdscan", "-host", "127.0.0.1", "-port", String.valueOf(port)).contains("fmpjd running on port")),
                "the daemon did not start on port " + port);
    }

    private Result run(String... binding)
    {
        String[] options = { "-np", "2", "-npernode", "2", "-hostfile", hostfile.toString(), "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(2)) };
        String[] app = { "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE, "quick" };
        String[] all = new String[options.length + binding.length + app.length];

        System.arraycopy(options, 0, all, 0, options.length);
        System.arraycopy(binding, 0, all, options.length, binding.length);
        System.arraycopy(app, 0, all, options.length + binding.length, app.length);

        return client.run(Duration.ofSeconds(90), "fmpjexec", all);
    }

    private static int count(String text, String what)
    {
        int count = 0;

        for(int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + 1))
            count++;

        return count;
    }

    @Test
    void aDaemonThatCannotBindTheRanksFailsTheJobAndSaysWhy()
    {
        startDaemon();

        Result result = run("-cpu-bind", "core");

        assertNotEquals(0, result.exitCode(), result.toString());
        assertEquals(1, count(result.output(), ERROR), "one error for the node, not one for each of its two ranks\n" + result);
    }

    @Test
    void withoutBindingTheDaemonSaysNothingAboutIt()
    {
        startDaemon();

        Result result = run();

        assertEquals(0, result.exitCode(), result.toString());
        assertFalse(result.contains("CPU binding"), result.toString());
    }

    @Test
    void aDaemonWithJhwlocBindsTheRanksAndSaysNothing()
    {
        assumeTrue(Files.exists(nodeWithJhwloc.path().resolve("lib").resolve(FastMpjHome.JHWLOC_LIBRARY)), "libjhwloc.so is not in fastmpj.it.native.dir");

        startDaemon(nodeWithJhwloc);

        Result result = run("-cpu-bind", "core", "-display-binding");

        assertEquals(0, result.exitCode(), result.toString());
        assertFalse(result.contains(ERROR), result.toString());
        assertTrue(result.contains("Rank 0 bound to 0x") && result.contains("Rank 1 bound to 0x"), result.toString());
    }
}
