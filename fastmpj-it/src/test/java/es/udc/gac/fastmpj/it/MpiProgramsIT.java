package es.udc.gac.fastmpj.it;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.harness.Coverage;
import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.MpiPrograms;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.TestApps;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs every program of the suite ({@code es.udc.gac.fastmpj.it.mpi}) with the numbers of processes and the devices
 * that its {@link MpiProgram} manifest asks for. The devices that run are those of {@code -Dfastmpj.it.devices}
 * (default {@code niodev,smdev}); the rest are left out of the matrix and the report says which.
 */
class MpiProgramsIT
{
    private static final Set<MpiProgram.Device> ENABLED = MpiPrograms.enabledDevices(System.getProperty("fastmpj.it.devices", "niodev,smdev"));

    private static final List<Class<?>> PROGRAMS = MpiPrograms.programs(TestApps.classes(), MpiPrograms.PACKAGE);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    @BeforeAll
    static void extract()
    {
        List<String> problems = MpiPrograms.requirements(ENABLED, System.getProperty("fastmpj.it.native.dir"), MpiPrograms.onPath("mpirun"));

        assertTrue(problems.isEmpty(), "A device that is enabled (fastmpj.it.devices) cannot run:\n" + String.join("\n", problems));

        fastmpj = FastMpjHome.extract(tmp);

        Set<MpiProgram.Device> notEnabled = MpiPrograms.notEnabled(PROGRAMS, ENABLED);

        if(!notEnabled.isEmpty())
            System.out.println("[MpiProgramsIT] devices that the programs list and are not enabled, so they do not run: " + notEnabled
                    + " (enable them with -Dfastmpj.it.devices=" + ENABLED.stream().map(MpiProgram.Device::id).reduce((a, b) -> a + "," + b).orElse("") + ",...)");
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

    static Stream<MpiPrograms.Case> cases()
    {
        return MpiPrograms.cases(PROGRAMS, ENABLED).stream();
    }

    /** A program without a manifest would never run: the build fails instead. */
    @Test
    void everyProgramHasAManifest()
    {
        List<Class<?>> without = MpiPrograms.withoutManifest(PROGRAMS);

        assertTrue(without.isEmpty(), "These programs have no @MpiProgram manifest, so nothing would run them: " + without);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theProgramPasses(MpiPrograms.Case c)
    {
        fastmpj.setCollectives(c.configuration());

        int port = c.device() == MpiProgram.Device.MPIDEV ? 0 : Ports.freeRange(c.np());
        List<String> line = MpiPrograms.commandLine(c, fastmpj.path(), TestApps.classes(), Coverage.jvmArguments(), port);

        MpiPrograms.assertGood(c, fastmpj.runLine(tmp, c.timeout(), line));
    }

    @Test
    void thereIsSomethingToRun()
    {
        assertEquals(false, cases().findAny().isEmpty(), "No program runs with the devices " + ENABLED);
    }
}
