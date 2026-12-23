package es.udc.gac.fastmpj.runtime;

import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationFillupStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationRoundRobinStrategy;
import es.udc.gac.fastmpj.runtime.cli.CommandParser;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobRequestTest
{
    private static JobRequest parse(String... args)
    {
        return JobRequest.parse(CommandParser.parse(JobRunner.RUN_SPEC, args));
    }

    private static String error(String... args)
    {
        return assertThrows(FMPJUsageException.class, () -> parse(args)).getMessage();
    }

    private static JobRequest parseIn(Map<String, String> shell, String... args)
    {
        return JobRequest.parse(CommandParser.parse(JobRunner.RUN_SPEC, args), shell::get);
    }

    @Test
    void aVariableWithoutAValueTakesTheOneOfTheShell()
    {
        JobRequest request = parseIn(Map.of("A", "x=y", "EMPTY", "", "B", "of the shell"), "-env", "A", "-env", "EMPTY", "-env", "B=given",
                "-class", "my.Main");

        assertEquals(Map.of("A", "x=y", "EMPTY", "", "B", "given"), request.spec().env());
    }

    @Test
    void aVariableWithoutAValueThatTheShellDoesNotHaveIsAnError()
    {
        String message = assertThrows(FMPJUsageException.class, () -> parseIn(Map.of(), "-env", "MISSING", "-class", "my.Main")).getMessage();

        assertTrue(message.contains("MISSING") && message.contains("-env"), message);
    }

    @Test
    void withoutOptionsTheJobIsTheDefaultOneAndItsSizeIsLeftToTheMachines()
    {
        JobRequest request = parse("-class", "my.Main");

        assertFalse(request.nprocsGiven());
        assertEquals(FMPJRuntimeUtil.DEFAULT_NP, request.spec().nprocs());
        assertEquals(FMPJRuntimeUtil.DEFAULT_DEVICE, request.spec().device());
        assertEquals("my.Main", request.spec().className());
        assertNull(request.hostfile());
        assertEquals(DaemonServer.NO_PORT, request.port());
        assertEquals(0, request.npernode());
        assertFalse(request.displayMap());
        assertInstanceOf(FMPJAllocationFillupStrategy.class, request.strategy());
    }

    @Test
    void everyOptionOfTheJobIsInTheRequest()
    {
        JobRequest request = parse("-np", "6", "-npernode", "2", "-hostfile", "machines.txt", "-port", "11111", "-dev", "niodev", "-dport", "30000",
                "-psl", "1000", "-wdir", "/work", "-cpu-bind", "core", "-display-binding", "-display-map", "-round-robin", "-tag-output",
                "-cp", "/a.jar", "-cp", "/b.jar", "-env", "K=v", "-Xmx64M", "-class", "my.Main", "x", "y");

        assertTrue(request.nprocsGiven());
        assertEquals(6, request.spec().nprocs());
        assertEquals(2, request.npernode());
        assertEquals("machines.txt", request.hostfile());
        assertEquals(11111, request.port());
        assertEquals(30000, request.spec().devicePort());
        assertEquals(1000, request.spec().psl());
        assertEquals("/work", request.spec().wdir());
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_CORE, request.spec().cpuBinding());
        assertTrue(request.spec().displayBinding());
        assertTrue(request.displayMap());
        assertInstanceOf(FMPJAllocationRoundRobinStrategy.class, request.strategy());
        assertTrue(request.spec().tagOutput());
        assertEquals("/a.jar" + FMPJRuntimeUtil.OS_PATH_SEPARATOR + "/b.jar", request.spec().userClasspath());
        assertEquals(Map.of("K", "v"), request.spec().env());
        assertEquals(List.of("-Xmx64M"), request.spec().jvmArgs());
        assertEquals(List.of("x", "y"), request.spec().appArgs());
    }

    @Test
    void theValueOfAnEnvironmentVariableIsEverythingAfterTheFirstEqualsSign()
    {
        JobRequest request = parse("-env", "A=x=y", "-env", "B=", "-class", "my.Main");

        assertEquals(Map.of("A", "x=y", "B", ""), request.spec().env());
    }

    @Test
    void smdevDoesNotTagTheOutputBecauseItsRanksShareTheStreams()
    {
        assertFalse(parse("-dev", "smdev", "-tag-output", "-class", "my.Main").spec().tagOutput());
        assertTrue(parse("-dev", "niodev", "-tag-output", "-class", "my.Main").spec().tagOutput());
    }

    @Test
    void theTwoPlacementStrategiesCannotBeAskedTogether()
    {
        assertTrue(error("-round-robin", "-fill-up", "-class", "my.Main").contains("cannot be used together"));
    }

    @Test
    void theNativeMpiDeviceIsNotForTheFastMpjRuntime()
    {
        assertTrue(error("-dev", "mpidev", "-class", "my.Main").contains("native MPI device"));
    }

    @Test
    void theRunAndExecCommandsTakeTheSameOptions()
    {
        String[] args = {"-np", "2", "-hostfile", "m", "-dev", "niodev", "-class", "my.Main", "a"};
        JobRequest run = JobRequest.parse(CommandParser.parse(JobRunner.RUN_SPEC, args));
        JobRequest exec = JobRequest.parse(CommandParser.parse(JobRunner.EXEC_SPEC, args));

        assertEquals(run.spec().toString(), exec.spec().toString());
        assertEquals(run.hostfile(), exec.hostfile());
    }
}
