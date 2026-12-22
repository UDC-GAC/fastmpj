package es.udc.gac.fastmpj.it;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Result;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A mistake in conf/collectives.properties stops the processes when they start, with a message that says what and where,
 * before any of them has talked to the others.
 */
class CollectivesConfigIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @AfterEach
    void restore()
    {
        fastmpj.setCollectives(Map.of());
    }

    private Result hello(int processes)
    {
        return fastmpj.run(TIMEOUT, "fmpjrun", "-np", String.valueOf(processes), "-dev", "niodev", "-cp",
                fastmpj.path().resolve("lib").resolve("mpj-examples.jar").toString(), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");
    }

    @Test
    void aValidFileThatChangesOneKeyRuns()
    {
        fastmpj.setCollectives(Map.of("bcast11", "1"));

        Result result = hello(2);

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Hello World from 1 of 2"), result.toString());
    }

    @Test
    void anAlgorithmThatTheOperationDoesNotHaveStopsTheJob()
    {
        fastmpj.setCollectives(Map.of("bcast11", "999"));

        Result result = hello(2);

        assertTrue(result.exitCode() != 0, result.toString());
        assertTrue(result.contains("bcast11=999"), result.toString());
        assertTrue(result.contains("collectives.properties"), result.toString());
        assertTrue(!result.contains("Hello World"), "a process ran: " + result);
    }

    @Test
    void aKeyThatIsNotKnownStopsTheJob()
    {
        fastmpj.setCollectives(Map.of("bcast1l", "1"));

        Result result = hello(2);

        assertTrue(result.exitCode() != 0, result.toString());
        assertTrue(result.contains("bcast1l"), result.toString());
    }
}
