package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Result;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The environment that {@code fmpjrun-ext} gives to the JVM of a rank. It is run by the launcher of an MPI implementation, which is not needed here: the JVM is a stand-in
 * that prints what it got. Open MPI 5 over UCX installs a handler for SIGSEGV when the process calls {@code MPI_Init}, and HotSpot uses that signal for its own purposes
 * (an implicit null check that finds a null, for instance, which it handles by itself), so the handler kills the JVM at random, and on JDK 17 and 21 every time that a program
 * loads classes after the code has been compiled. The script keeps UCX from handling SIGSEGV unless the user has chosen otherwise.
 */
class ExternalLauncherIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;
    static Path javaHome;

    @BeforeAll
    static void extract() throws IOException
    {
        fastmpj = FastMpjHome.extract(tmp);

        Path java = Files.createDirectories(tmp.resolve("jdk").resolve("bin")).resolve("java");

        Files.writeString(java, "#!/bin/sh\n"
                + "if [ \"${UCX_ERROR_SIGNALS+set}\" = set ]; then echo \"UCX_ERROR_SIGNALS=[$UCX_ERROR_SIGNALS]\"; else echo 'UCX_ERROR_SIGNALS is not defined'; fi\n");
        assertTrue(java.toFile().setExecutable(true));
        javaHome = tmp.resolve("jdk");
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    /** What the JVM of a rank sees: {@code env} gives the variable (or removes it) to the script, as the shell that runs {@code mpirun} would. */
    private static Result run(String ucx, String device)
    {
        List<String> line = new ArrayList<>(List.of("env"));

        line.add(ucx == null ? "-u" : "UCX_ERROR_SIGNALS=" + ucx);

        if(ucx == null)
            line.add("UCX_ERROR_SIGNALS");

        line.addAll(List.of("JAVA_HOME=" + javaHome, "FMPJ_HOME=" + fastmpj.path(), fastmpj.path().resolve("bin").resolve("fmpjrun-ext").toString(), "-spawner", "mpi", "-dev", device,
                "-class", "some.App"));

        return fastmpj.runLine(tmp, TIMEOUT, line);
    }

    @Test
    void ucxDoesNotHandleSigsegvWhenTheUserHasNotSaidAnything()
    {
        Result result = run(null, "mpidev");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("UCX_ERROR_SIGNALS=[]"), result.toString());
    }

    @Test
    void whatTheUserChoseIsKept()
    {
        Result result = run("bus,fpe", "mpidev");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("UCX_ERROR_SIGNALS=[bus,fpe]"), result.toString());
    }

    @Test
    void anEmptyValueThatTheUserChoseIsKept()
    {
        Result result = run("", "mpidev");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("UCX_ERROR_SIGNALS=[]"), result.toString());
    }

    @Test
    void everyDeviceGetsIt()
    {
        for(String device : List.of("niodev", "smdev"))
        {
            Result result = run(null, device);

            assertEquals(0, result.exitCode(), device + "\n" + result);
            assertTrue(result.contains("UCX_ERROR_SIGNALS=[]"), device + "\n" + result);
        }
    }
}
