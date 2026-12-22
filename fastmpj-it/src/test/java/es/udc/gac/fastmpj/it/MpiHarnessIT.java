package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.MpiPrograms;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.TestApps;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rules of {@link MpiPrograms} and {@code Check} with real jobs: a failed check, a wrong number of processes, a program
 * that leaves quietly and one that aborts with a code, as the runtime reports them. The programs are the modes of {@code CheckSample}.
 */
class MpiHarnessIT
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
    void killLeftovers()
    {
        fastmpj.killAll();
    }

    private Result run(String device, int np, String mode)
    {
        return fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", String.valueOf(np), "-dev", device, "-dport", String.valueOf(Ports.freeRange(np)), "-cp",
                TestApps.classes().toString(), "-class", TestApps.CHECK_SAMPLE, mode);
    }

    private static Optional<String> problem(int expectedExit, Result result)
    {
        return MpiPrograms.problem(TestApps.CHECK_SAMPLE, expectedExit, result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aProgramThatReachesItsEndIsGood(String device)
    {
        Result result = run(device, 2, "pass");

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(Optional.empty(), problem(0, result), result.toString());
        assertEquals(1, result.count("PASSED " + TestApps.CHECK_SAMPLE), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aFailedCheckEndsTheJobWithOneEvenIfTheOtherRanksWaitInTheFinalBarrier(String device)
    {
        Result result = run(device, 2, "fail");

        assertFalse(result.timedOut(), result.toString());
        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("rank 1: count: expected <3> but was <4>"), result.toString());
        assertFalse(result.contains("PASSED"), result.toString());
        assertTrue(problem(0, result).isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aWrongNumberOfProcessesIsAFailureAndNotASilentSuccess(String device)
    {
        Result result = run(device, 2, "wrong-np");

        assertFalse(result.timedOut(), result.toString());
        assertEquals(1, result.exitCode(), result.toString());
        assertTrue(result.contains("this program needs exactly 4 processes, got 2"), result.toString());
        assertTrue(problem(0, result).isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aProgramThatLeavesBeforeItsEndEndsWithZeroButIsNotGood(String device)
    {
        Result result = run(device, 2, "silent");

        assertEquals(0, result.exitCode(), result.toString());
        Optional<String> problem = problem(0, result);

        assertTrue(problem.isPresent(), result.toString());
        assertTrue(problem.get().contains("left before its end"), problem.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void aProgramThatAbortsWithACodeIsGoodWhenThatCodeIsExpected(String device)
    {
        Result result = run(device, 2, "abort5");

        assertEquals(5, result.exitCode(), result.toString());
        assertEquals(Optional.empty(), problem(5, result), result.toString());
        assertTrue(problem(0, result).isPresent());
    }

    private Result values(String... keys)
    {
        List<String> args = new ArrayList<>(List.of("-np", "1", "-dev", "niodev", "-dport", String.valueOf(Ports.freeRange(1)), "-cp", TestApps.classes().toString(), "-class", TestApps.CONFIG_VALUE));

        args.addAll(List.of(keys));
        return fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", args.toArray(new String[0]));
    }

    @Test
    void theRanksReadTheCollectivesThatTheHarnessWritesAndTheDefaultsAgain()
    {
        Result defaults = values("bcast11", "bcast22", "gatherSize");

        assertEquals(0, defaults.exitCode(), defaults.toString());
        assertTrue(defaults.contains("bcast11=3") && defaults.contains("bcast22=1") && defaults.contains("gatherSize=1024"), defaults.toString());

        fastmpj.setCollectives(Map.of("bcast11", "4", "bcast22", "5"));

        Result forced = values("bcast11", "bcast22", "gatherSize");

        assertTrue(forced.contains("bcast11=4") && forced.contains("bcast22=5"), forced.toString());
        assertTrue(forced.contains("gatherSize=1024"), "what is not changed keeps its value: " + forced);

        fastmpj.setCollectives(Map.of("bcast21", "2"));

        Result other = values("bcast11", "bcast21");

        assertTrue(other.contains("bcast11=3") && other.contains("bcast21=2"), "each change starts from the distribution, not from the last one: " + other);

        fastmpj.setCollectives(Map.of());

        Result restored = values("bcast11", "bcast21");

        assertTrue(restored.contains("bcast11=3") && restored.contains("bcast21=1"), restored.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void passedPrintedTwiceIsNotGood(String device)
    {
        Result result = run(device, 2, "twice");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(problem(0, result).get().contains("2 times"), result.toString());
    }

    @Test
    void theNativeLibrariesOfTheDirectoryAreCopiedIntoTheCopyOfTheDistribution(@TempDir Path natives, @TempDir Path parent) throws IOException
    {
        String property = "fastmpj.it.native.dir";
        String saved = System.getProperty(property);

        try
        {
            for(String library : MpiPrograms.MPIDEV_LIBRARIES)
                Files.writeString(natives.resolve(library), "not really a library");

            Files.writeString(natives.resolve("other.txt"), "not a library");

            System.clearProperty(property);

            try(FastMpjHome without = FastMpjHome.extract(parent, "without"))
            {
                assertFalse(Files.exists(without.path().resolve("lib").resolve("libmpidev.so")), "the distribution has no native libraries");
            }

            System.setProperty(property, natives.toString());

            try(FastMpjHome with = FastMpjHome.extract(parent, "with"))
            {
                for(String library : MpiPrograms.MPIDEV_LIBRARIES)
                    assertEquals("not really a library", Files.readString(with.path().resolve("lib").resolve(library)));

                assertFalse(Files.exists(with.path().resolve("lib").resolve("other.txt")), "only the libraries of mpidev are copied");
            }
        }
        finally
        {
            if(saved == null)
                System.clearProperty(property);
            else
                System.setProperty(property, saved);
        }
    }

    @Test
    void theLibrariesAndTheSettingsOfIbvdevAreCopiedIntoTheCopyOfTheDistribution(@TempDir Path prefix, @TempDir Path parent) throws IOException
    {
        String property = "fastmpj.it.native.dir";
        String saved = System.getProperty(property);
        Path lib = Files.createDirectories(prefix.resolve("lib"));

        try
        {
            for(String library : MpiPrograms.IBVDEV_LIBRARIES)
                Files.writeString(lib.resolve(library), "not really a library: " + library);

            Files.writeString(Files.createDirectories(prefix.resolve("etc")).resolve(MpiPrograms.IBVX_CONFIGURATION), "IBVX_INIT=TCP_V3\n");
            System.setProperty(property, lib.toString());

            try(FastMpjHome with = FastMpjHome.extract(parent, "with"))
            {
                for(String library : MpiPrograms.IBVDEV_LIBRARIES)
                    assertEquals("not really a library: " + library, Files.readString(with.path().resolve("lib").resolve(library)));

                assertEquals("IBVX_INIT=TCP_V3\n", Files.readString(with.path().resolve("etc").resolve(MpiPrograms.IBVX_CONFIGURATION)),
                        "the settings of IBVX, which ibvdev cannot start without");
            }
        }
        finally
        {
            if(saved == null)
                System.clearProperty(property);
            else
                System.setProperty(property, saved);
        }
    }
}
