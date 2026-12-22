package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Result;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where the nodes come from. No command reads a file called {@code machines} that nobody asked for: the commands that work on the
 * daemons of a list of nodes need {@code -hostfile}, and {@code fmpjrun} and {@code fmpjexec} run on this machine without it.
 */
class HostfileIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static Path workDir;

    @BeforeAll
    static void extract() throws IOException
    {
        fastmpj = FastMpjHome.extract(tmp);
        workDir = Files.createDirectory(tmp.resolve("work"));
        // The file that the old default would have read; the nodes in it do not exist, so any use of it would be noticed
        Files.writeString(workDir.resolve("machines"), "no-such-node.invalid\n");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjdboot", "fmpjdallexit", "fmpjdtrace", "fmpjdkilljobs"})
    void aCommandOnSeveralNodesAsksForTheHostfile(String command)
    {
        Result result = fastmpj.runIn(workDir, TIMEOUT, command);

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("-hostfile"), result.toString());
        assertFalse(result.contains("no-such-node"), "it read the file machines: " + result);
        assertFalse(result.contains("Exception"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"fmpjdboot", "fmpjdallexit", "fmpjdtrace", "fmpjdkilljobs", "fmpjrun", "fmpjexec"})
    void theHelpDoesNotPromiseAFileCalledMachines(String command)
    {
        Result result = fastmpj.run(TIMEOUT, command, "-h");

        assertEquals(0, result.exitCode(), result.toString());
        assertFalse(result.contains("default: machines"), result.toString());
    }

    @Test
    void theCommandsThatRunAJobSayWhatHappensWithoutHostfile()
    {
        for(String command : new String[] {"fmpjrun", "fmpjexec"})
            // The help wraps its lines, so the phrase may be split between two of them
            assertTrue(fastmpj.run(TIMEOUT, command, "-h").output().replaceAll("\\s+", " ").contains("runs on this machine"), command);
    }

    @Test
    void aJobWithoutHostfileRunsHereAndIgnoresTheFileMachines()
    {
        Result result = fastmpj.runIn(workDir, TIMEOUT, "fmpjrun", "-np", "1", "-dev", "niodev", "-cp",
                fastmpj.path().resolve("lib").resolve("mpj-examples.jar").toString(), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 0 of 1"), result.toString());
        assertFalse(result.contains("no-such-node"), result.toString());
    }
}
