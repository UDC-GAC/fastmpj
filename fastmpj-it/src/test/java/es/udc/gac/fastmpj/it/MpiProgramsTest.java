package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.MpiPrograms;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.sample.Annotated;
import es.udc.gac.fastmpj.it.harness.sample.Bare;
import es.udc.gac.fastmpj.it.harness.sample.BrokenOnMpidev;
import es.udc.gac.fastmpj.it.harness.sample.Defaults;
import es.udc.gac.fastmpj.it.harness.sample.KnownBroken;
import es.udc.gac.fastmpj.it.harness.sample.Sweeping;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules that decide whether a run of an MPI program is good: they do not need a distribution. */
class MpiProgramsTest
{
    private static final String PROGRAM = "es.udc.gac.fastmpj.it.mpi.env.Example";

    @TempDir
    Path dir;

    private static Result result(int exitCode, String output)
    {
        return new Result(exitCode, output, false, Duration.ofSeconds(1));
    }

    private static Optional<String> problem(int expectedExit, Result result)
    {
        return MpiPrograms.problem(PROGRAM, expectedExit, result);
    }

    @Test
    void aRunThatEndsWithZeroAndPrintsPassedOnceIsGood()
    {
        assertEquals(Optional.empty(), problem(0, result(0, "<0> hello\nPASSED " + PROGRAM + "\n<1> bye\n")));
    }

    @Test
    void aRunThatEndsWithZeroWithoutPassedLeftSilentlyAndIsNotGood()
    {
        Optional<String> problem = problem(0, result(0, "<0> hello\n"));

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("PASSED"), problem.get());
    }

    @Test
    void passedTwiceIsNotGood()
    {
        Optional<String> problem = problem(0, result(0, "PASSED " + PROGRAM + "\nPASSED " + PROGRAM + "\n"));

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("2 times"), problem.get());
    }

    @Test
    void passedOfAnotherProgramDoesNotCount()
    {
        assertTrue(problem(0, result(0, "PASSED some.other.Program\n")).isPresent());
    }

    @Test
    void passedInTheMiddleOfALineDoesNotCount()
    {
        assertTrue(problem(0, result(0, "xx PASSED " + PROGRAM + "\n")).isPresent());
    }

    @Test
    void aFailureExitCodeIsNotGoodEvenIfPassedWasPrinted()
    {
        Optional<String> problem = problem(0, result(1, "PASSED " + PROGRAM + "\n"));

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("exit code 1"), problem.get());
    }

    @Test
    void aRunThatTimedOutIsNotGood()
    {
        Optional<String> problem = problem(0, new Result(-1, "PASSED " + PROGRAM + "\n", true, Duration.ofSeconds(30)));

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("did not end"), problem.get());
    }

    @Test
    void aProgramThatMustExitWithACodeIsGoodOnlyWithThatCodeAndWithoutPassed()
    {
        assertEquals(Optional.empty(), problem(5, result(5, "Abort(5) was called\n")));
        assertTrue(problem(5, result(0, "")).isPresent());
        assertTrue(problem(5, result(1, "")).isPresent());
        assertTrue(problem(5, result(5, "PASSED " + PROGRAM + "\n")).isPresent());
    }

    @Test
    void theBannerOfTheRuntimeIsNotPartOfTheProblem()
    {
        String banner = "#------------------\n#   FastMPJ 2.0.0\n#------------------\n# Device : <niodev>\n#------------------\n";
        String problem = problem(0, result(1, banner + "rank 1: count: expected <3> but was <4>\n")).get();

        assertFalse(problem.contains("Device"), problem);
        assertTrue(problem.contains("expected <3> but was <4>"), problem);
        assertTrue(problem(0, result(1, "#---\n<0> a line of the program\n# not the banner: it comes after the first line of the program\n")).get().contains("# not the banner"));
    }

    @Test
    void theProblemShowsTheOutputToFindOutWhy()
    {
        assertTrue(problem(0, result(1, "rank 1: count: expected <3> but was <4>\n")).get().contains("expected <3> but was <4>"));
    }

    @Test
    void theManifestHasDefaults()
    {
        MpiProgram manifest = Defaults.class.getAnnotation(MpiProgram.class);

        assertEquals(60, manifest.timeoutSeconds());
        assertEquals(0, manifest.exitCode());
        assertEquals("", manifest.knownFailure());
        assertEquals(Set.of(MpiProgram.Device.values()), Set.of(manifest.devices()));
    }

    @Test
    void everyDeviceHasItsIdAndAnUnknownOneIsAnError()
    {
        assertEquals("niodev", MpiProgram.Device.NIODEV.id());
        assertEquals("ibvdev", MpiProgram.Device.IBVDEV.id());
        assertEquals(MpiProgram.Device.MPIDEV, MpiProgram.Device.of("mpidev"));
        assertThrows(IllegalArgumentException.class, () -> MpiProgram.Device.of("niodv"));
    }

    @Test
    void theEnabledDevicesAreReadFromAList()
    {
        assertEquals(Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV), MpiPrograms.enabledDevices("niodev,smdev"));
        assertEquals(Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.IBVDEV), MpiPrograms.enabledDevices(" niodev , ibvdev "));
    }

    @Test
    void aMistypedDeviceIsAnErrorAndNotSilentlyIgnored()
    {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> MpiPrograms.enabledDevices("niodev,smdv"));

        assertTrue(e.getMessage().contains("smdv"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> MpiPrograms.enabledDevices(""));
    }

    private static Path testClasses() throws URISyntaxException
    {
        return Path.of(MpiProgramsTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    @Test
    void discoveryFindsTheClassesWithMainAndIgnoresTheOthers() throws Exception
    {
        List<Class<?>> programs = MpiPrograms.programs(testClasses(), "es.udc.gac.fastmpj.it.harness.sample");
        Set<String> names = programs.stream().map(Class::getSimpleName).collect(Collectors.toSet());

        assertEquals(Set.of("Annotated", "Bare", "BrokenOnMpidev", "Defaults", "KnownBroken", "Sweeping"), names);
    }

    @Test
    void theGuardFindsTheProgramsWithoutAManifest() throws Exception
    {
        List<Class<?>> programs = MpiPrograms.programs(testClasses(), "es.udc.gac.fastmpj.it.harness.sample");

        assertEquals(List.of(Bare.class), MpiPrograms.withoutManifest(programs));
    }

    @Test
    void theMatrixHasOneCasePerProgramProcessCountAndEnabledDevice()
    {
        List<MpiPrograms.Case> cases = MpiPrograms.cases(List.of(Annotated.class), Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV));

        assertEquals(Set.of("niodev 2", "niodev 4", "smdev 2", "smdev 4"), cases.stream().map(c -> c.device().id() + " " + c.np()).collect(Collectors.toSet()));
        assertEquals(4, cases.size());
        assertTrue(cases.get(0).toString().contains("Annotated"), cases.get(0).toString());
    }

    @Test
    void aDeviceThatIsNotEnabledProducesNoCasesButIsReported()
    {
        Set<MpiProgram.Device> enabled = Set.of(MpiProgram.Device.NIODEV);

        assertTrue(MpiPrograms.cases(List.of(Annotated.class), enabled).stream().noneMatch(c -> c.device() == MpiProgram.Device.IBVDEV));
        assertEquals(Set.of(MpiProgram.Device.SMDEV, MpiProgram.Device.IBVDEV), MpiPrograms.notEnabled(List.of(Annotated.class), enabled));
    }

    @Test
    void aProgramNeverRunsOnADeviceItDoesNotListEvenIfItIsEnabled()
    {
        Set<MpiProgram.Device> all = Set.of(MpiProgram.Device.values());

        assertTrue(MpiPrograms.cases(List.of(Annotated.class), all).stream().noneMatch(c -> c.device() == MpiProgram.Device.MPIDEV));
    }

    @Test
    void aProgramWithoutAManifestIsLeftToTheGuardAndDoesNotBreakTheMatrix()
    {
        Set<MpiProgram.Device> all = Set.of(MpiProgram.Device.values());

        assertEquals(List.of(), MpiPrograms.cases(List.of(Bare.class), all));
        assertEquals(Set.of(), MpiPrograms.notEnabled(List.of(Bare.class), Set.of()));
    }

    private static MpiPrograms.Case caseOf(MpiProgram.Device device)
    {
        return MpiPrograms.cases(List.of(Sweeping.class), Set.of(device)).get(0);
    }

    @Test
    void aJobOfTheRuntimeIsRunWithFmpjrun()
    {
        List<String> line = MpiPrograms.commandLine(caseOf(MpiProgram.Device.NIODEV), Path.of("/home"), Path.of("/classes"), List.of("-Xa"), 20000);

        assertEquals(List.of("/home/bin/fmpjrun", "-Xa", "-np", "2", "-dev", "niodev", "-dport", "20000", "-cp", "/classes", "-class", Sweeping.class.getName()), line);
    }

    @Test
    void aJobOfMpidevIsRunByMpirunThroughFmpjrunExt()
    {
        List<String> line = MpiPrograms.commandLine(caseOf(MpiProgram.Device.MPIDEV), Path.of("/home"), Path.of("/classes"), List.of("-Xa"), 20000);

        assertEquals(List.of("mpirun", "--oversubscribe", "-np", "2", "/home/bin/fmpjrun-ext", "-spawner", "mpi", "-dev", "mpidev", "-cp", "/classes", "-class",
                Sweeping.class.getName()), line);
    }

    @Test
    void nothingIsRequiredOfTheDevicesThatNeedNoNativeCode()
    {
        assertEquals(List.of(), MpiPrograms.requirements(Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV), null, false));
    }

    @Test
    void mpidevNeedsMpirunAndTheDirectoryOfItsLibraries()
    {
        List<String> problems = MpiPrograms.requirements(Set.of(MpiProgram.Device.MPIDEV), null, false);

        assertEquals(2, problems.size(), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("fastmpj.it.native.dir")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("mpirun")), problems.toString());
    }

    @Test
    void mpidevNeedsBothLibrariesInTheDirectory() throws IOException
    {
        Files.createFile(dir.resolve("libmpidev.so"));

        List<String> problems = MpiPrograms.requirements(Set.of(MpiProgram.Device.MPIDEV), dir.toString(), true);

        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("libmpi_spawner.so"), problems.toString());
        assertTrue(problems.get(0).contains(dir.toString()), problems.toString());
    }

    @Test
    void mpidevIsReadyWithMpirunAndBothLibraries() throws IOException
    {
        Files.createFile(dir.resolve("libmpidev.so"));
        Files.createFile(dir.resolve("libmpi_spawner.so"));

        assertEquals(List.of(), MpiPrograms.requirements(Set.of(MpiProgram.Device.MPIDEV, MpiProgram.Device.NIODEV), dir.toString(), true));
    }

    @Test
    void ibvdevNeedsTheDirectoryOfItsLibrariesAndNoMpirun()
    {
        List<String> problems = MpiPrograms.requirements(Set.of(MpiProgram.Device.IBVDEV), null, false);

        assertEquals(1, problems.size(), problems.toString());
        assertTrue(problems.get(0).contains("fastmpj.it.native.dir"), problems.toString());
    }

    @Test
    void ibvdevNeedsItsLibrariesAndTheConfigurationFileOfIbvx() throws IOException
    {
        Path lib = Files.createDirectories(dir.resolve("lib"));

        Files.createFile(lib.resolve("libibvdev.so"));

        List<String> problems = MpiPrograms.requirements(Set.of(MpiProgram.Device.IBVDEV), lib.toString(), false);

        assertEquals(3, problems.size(), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("libibvx.so,") || p.contains("libibvx.so ")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("libibvx.so.1")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("ibvx.conf") && p.contains(dir.resolve("etc").toString())), problems.toString());
    }

    @Test
    void ibvdevIsReadyWithItsLibrariesAndTheConfigurationFile() throws IOException
    {
        Path lib = Files.createDirectories(dir.resolve("lib"));

        for(String library : MpiPrograms.IBVDEV_LIBRARIES)
            Files.createFile(lib.resolve(library));

        Files.createFile(Files.createDirectories(dir.resolve("etc")).resolve(MpiPrograms.IBVX_CONFIGURATION));

        assertEquals(List.of(), MpiPrograms.requirements(Set.of(MpiProgram.Device.IBVDEV, MpiProgram.Device.NIODEV), lib.toString(), false));
    }

    @Test
    void aKnownFailureOfOneDeviceMarksOnlyTheRunsOfThatDevice()
    {
        List<MpiPrograms.Case> cases = MpiPrograms.cases(List.of(BrokenOnMpidev.class), Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.MPIDEV));

        assertEquals(2, cases.size());

        for(MpiPrograms.Case c : cases)
            if(c.device() == MpiProgram.Device.MPIDEV)
                assertEquals(Optional.of("the context travels in the tag"), c.knownFailure());
            else
                assertEquals(Optional.empty(), c.knownFailure());
    }

    @Test
    void aRunOfTheDeviceThatFailsAsKnownIsSkippedAndOneThatPassesFailsTheBuild()
    {
        MpiPrograms.Case broken = MpiPrograms.cases(List.of(BrokenOnMpidev.class), Set.of(MpiProgram.Device.MPIDEV)).get(0);
        String name = BrokenOnMpidev.class.getName();

        assertThrows(TestAbortedException.class, () -> MpiPrograms.assertGood(broken, result(1, "CheckFailed: it broke")));
        assertThrows(AssertionFailedError.class, () -> MpiPrograms.assertGood(broken, result(0, "PASSED " + name)));
    }

    @Test
    void theCaseKnowsHowToBeRun()
    {
        MpiPrograms.Case c = MpiPrograms.cases(List.of(Annotated.class), Set.of(MpiProgram.Device.SMDEV)).get(0);

        assertEquals(Annotated.class.getName(), c.program());
        assertEquals(Duration.ofSeconds(60), c.timeout());
        assertEquals(0, c.exitCode());
        assertFalse(c.knownFailure().isPresent());
    }

    private static MpiPrograms.Case caseOf(Class<?> program)
    {
        return MpiPrograms.cases(List.of(program), Set.of(MpiProgram.Device.NIODEV)).get(0);
    }

    @Test
    void aGoodRunPassesTheAssertion()
    {
        MpiPrograms.Case c = caseOf(Annotated.class);

        MpiPrograms.assertGood(c, result(0, "PASSED " + c.program() + "\n"));
    }

    @Test
    void aBadRunFailsTheAssertionWithWhatWentWrong()
    {
        MpiPrograms.Case c = caseOf(Annotated.class);
        AssertionFailedError e = assertThrows(AssertionFailedError.class, () -> MpiPrograms.assertGood(c, result(1, "rank 1: count: expected <3> but was <4>\n")));

        assertTrue(e.getMessage().contains("exit code 1") && e.getMessage().contains("expected <3> but was <4>"), e.getMessage());
        assertTrue(e.getMessage().startsWith(c.toString()), "the message starts with the case: " + e.getMessage());
    }

    @Test
    void aKnownFailureThatFailsIsSkippedWithItsReason()
    {
        MpiPrograms.Case c = caseOf(KnownBroken.class);
        TestAbortedException e = assertThrows(TestAbortedException.class, () -> MpiPrograms.assertGood(c, result(1, "MPIException: Not implemented\n")));

        assertTrue(e.getMessage().contains("Datatype.Vector is not implemented"), e.getMessage());
        assertTrue(e.getMessage().contains("exit code 1"), e.getMessage());
        assertTrue(e.getMessage().contains("MPIException: Not implemented"), "the skip says what really failed: " + e.getMessage());
    }

    @Test
    void aKnownFailureThatPassesFailsTheBuildToAskForTheMarkToBeRemoved()
    {
        MpiPrograms.Case c = caseOf(KnownBroken.class);
        AssertionFailedError e = assertThrows(AssertionFailedError.class, () -> MpiPrograms.assertGood(c, result(0, "PASSED " + c.program() + "\n")));

        assertTrue(e.getMessage().contains("remove knownFailure"), e.getMessage());
    }

    @Test
    void aProgramWithoutAlgorithmsHasNoConfiguration()
    {
        for(MpiPrograms.Case c : MpiPrograms.cases(List.of(Annotated.class), Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV)))
            assertEquals(Map.of(), c.configuration(), c.toString());
    }

    @Test
    void everyAlgorithmOfASweepIsOneMoreCaseWithItsOwnNumbersOfProcessesAndDevices()
    {
        List<MpiPrograms.Case> cases = MpiPrograms.cases(List.of(Sweeping.class), Set.of(MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV));
        List<String> forced = cases.stream().filter(c -> !c.configuration().isEmpty()).map(MpiPrograms.Case::toString).collect(Collectors.toList());

        // bcast: 2 algorithms x np 3 and 4 x niodev (the default device of a sweep); gather: 1 algorithm x np 3 x both devices
        assertEquals(Set.of("Sweeping np=3 niodev bcast=1", "Sweeping np=4 niodev bcast=1", "Sweeping np=3 niodev bcast=3", "Sweeping np=4 niodev bcast=3",
                "Sweeping np=3 niodev gather=12", "Sweeping np=3 smdev gather=12"), Set.copyOf(forced));
        assertEquals(6, forced.size());
        // and the plain cases are still there: np 2 and 4 on both devices
        assertEquals(4, cases.size() - forced.size());
    }

    @Test
    void aForcedAlgorithmIsWrittenInTheFourCellsOfTheTableOfCollectivesProperties()
    {
        MpiPrograms.Case c = MpiPrograms.cases(List.of(Sweeping.class), Set.of(MpiProgram.Device.NIODEV)).stream().filter(x -> x.toString().endsWith("bcast=3")).findFirst().get();

        assertEquals(Map.of("bcast11", "3", "bcast12", "3", "bcast21", "3", "bcast22", "3"), c.configuration());
    }

    @Test
    void aSweepOnADeviceThatIsNotEnabledProducesNothingButTheDeviceIsReported()
    {
        List<MpiPrograms.Case> cases = MpiPrograms.cases(List.of(Sweeping.class), Set.of(MpiProgram.Device.SMDEV));

        assertTrue(cases.stream().noneMatch(c -> c.toString().contains("bcast=")), cases.toString());
        assertTrue(MpiPrograms.notEnabled(List.of(Sweeping.class), Set.of(MpiProgram.Device.SMDEV)).contains(MpiProgram.Device.NIODEV));
    }
}
