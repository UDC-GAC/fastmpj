package es.udc.gac.fastmpj.runtime.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJUsageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.config;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.describe;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.gridEngine;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.slurm;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.torque;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where a job can run, as each launcher finds it: a value that comes out of the call and that the launcher does not keep, so
 * that discovering the nodes and starting the daemons are two things.
 */
class LauncherNodesTest
{
    @TempDir
    Path dir;

    private Path file(String name, String content) throws IOException
    {
        Path file = dir.resolve(name);
        Files.writeString(file, content);

        return file;
    }

    // ---- the launchers that read a hostfile: the slots of a machine that does not say them are the ones the caller gives

    @Test
    void theHostfileLaunchersGiveTheMachinesTheDefaultSlotsOfTheCaller() throws IOException
    {
        Path hosts = file("hosts", "a\nb:4\nc\n");

        for(Launcher launcher : List.of(new SSHLauncher(config(dir, null), Map.of()), new ManualLauncher(config(dir, null), Map.of()),
                new WMILauncher(config(dir, null), Map.of())))
        {
            assertEquals(List.of("a:3", "b:4", "c:3"), describe(launcher.discover(hosts.toString(), 3).machines()), launcher.toString());
            assertEquals(List.of("a:1", "b:4", "c:1"), describe(launcher.discover(hosts.toString(), 1).machines()), launcher.toString());
        }
    }

    @Test
    void theHostnamesAreTheNamesOfTheMachinesInOrder() throws IOException
    {
        Launcher launcher = new ManualLauncher(config(dir, null), Map.of());

        assertEquals(List.of("a", "b", "c"), launcher.discover(file("hosts", "a\nb:4\nc\n").toString(), 1).hostnames());
    }

    @Test
    void aHostfileThatIsNotThereIsReported() throws IOException
    {
        Launcher launcher = new ManualLauncher(config(dir, null), Map.of());

        assertTrue(assertThrows(FMPJRuntimeException.class, () -> launcher.discover(dir.resolve("nothing").toString(), 1)).getMessage().contains("nothing"));
    }

    // ---- SLURM

    @Test
    void slurmGivesTheNodesOfTheJobAndItsNumberOfTasks() throws IOException
    {
        Launcher.Nodes nodes = new SLURMLauncher(config(dir, null), slurm("n[1-2]", "3(x2)", "2", "6")).discover(null, 1);

        assertEquals(List.of("n1:3", "n2:3"), describe(nodes.machines()));
        assertEquals(6, nodes.nprocs());
    }

    @Test
    void slurmAddsUpTheSlotsWhenTheJobDidNotAskForANumberOfTasks() throws IOException
    {
        Launcher.Nodes nodes = new SLURMLauncher(config(dir, null), slurm("n[1-3]", "2,4(x2)", "3", null)).discover(null, 1);

        assertEquals(List.of("n1:2", "n2:4", "n3:4"), describe(nodes.machines()));
        assertEquals(10, nodes.nprocs());
    }

    @Test
    void askingTwiceGivesTheSameAnswer() throws IOException
    {
        Launcher launcher = new SLURMLauncher(config(dir, null), slurm("n[1-3]", "2,4(x2)", "3", null));

        assertEquals(launcher.discover(null, 1).nprocs(), launcher.discover(null, 1).nprocs());
    }

    // ---- Grid Engine

    @Test
    void gridEngineGivesTheMachinesOfTheParallelEnvironmentAndItsSlots() throws IOException
    {
        Path pe = file("pe", "node1 2 all.q@node1 UNDEFINED\nnode2 3 all.q@node2 UNDEFINED\n");

        Launcher.Nodes nodes = new GridEngineLauncher(config(dir, null), gridEngine(pe, 2, 5)).discover(null, 1);

        assertEquals(List.of("node1:2", "node2:3"), describe(nodes.machines()));
        assertEquals(5, nodes.nprocs());
    }

    @Test
    void gridEngineWithoutHostsOrSlotsIsReported() throws IOException
    {
        Path pe = file("pe", "node1 2 all.q@node1 UNDEFINED\n");

        assertTrue(assertThrows(FMPJRuntimeException.class, () -> new GridEngineLauncher(config(dir, null), gridEngine(pe, 0, 2)).discover(null, 1)).getMessage()
                .startsWith("No hosts were found in the Grid Engine Parallel Environment: $NHOSTS <0>"));
        assertTrue(assertThrows(FMPJRuntimeException.class, () -> new GridEngineLauncher(config(dir, null), gridEngine(pe, 1, 0)).discover(null, 1)).getMessage()
                .startsWith("No slots were found in the Grid Engine Parallel Environment: $NSLOTS <0>"));
    }

    // ---- PBS/TORQUE

    @Test
    void torqueGivesTheNodesOfTheNodefileAndAddsUpTheirSlots() throws IOException
    {
        Path nodefile = file("nodes", "a\na\nb\n");

        Launcher.Nodes nodes = new TMLauncher(config(dir, null), torque(nodefile)).discover(null, 1);

        assertEquals(List.of("a:2", "b:1"), describe(nodes.machines()));
        assertEquals(3, nodes.nprocs());
    }

    @Test
    void theLaunchersThatDoNotKnowHowManyProcessesAJobHasSayTheDefault() throws IOException
    {
        assertEquals(es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil.DEFAULT_NP, new ManualLauncher(config(dir, null), Map.of()).discover(file("hosts", "a\n").toString(), 1).nprocs());
    }
    // ---- the nodes of a command on several machines: a scheduler gives them, the rest have to be told with a hostfile

    @Test
    void withoutAHostfileTheLaunchersThatReadOneAskForIt() throws IOException
    {
        for(Launcher launcher : List.of(new SSHLauncher(config(dir, null), Map.of()), new ManualLauncher(config(dir, null), Map.of()),
                new WMILauncher(config(dir, null), Map.of())))
        {
            FMPJUsageException e = assertThrows(FMPJUsageException.class, () -> launcher.nodes(null, 1), launcher.toString());

            assertTrue(e.getMessage().contains("-hostfile"), e.getMessage());
        }
    }

    @Test
    void withAHostfileTheNodesAreTheOnesInIt() throws IOException
    {
        Launcher launcher = new ManualLauncher(config(dir, null), Map.of());

        assertEquals(List.of("a:2", "b:4"), describe(launcher.nodes(file("hosts", "a\nb:4\n").toString(), 2).machines()));
    }

    @Test
    void aSchedulerGivesTheNodesWithoutAHostfile() throws IOException
    {
        Launcher launcher = new SLURMLauncher(config(dir, null), slurm("n[1-2]", "4(x2)", "2", "8"));

        assertEquals(List.of("n1", "n2"), launcher.nodes(null, 1).hostnames());
    }

    // ---- what the user is told

    private static String stderrOf(Runnable action)
    {
        PrintStream previous = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();

        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));

        try
        {
            action.run();
        }
        finally
        {
            System.setErr(previous);
        }

        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aHostfileUnderASchedulerIsIgnoredAndTheUserIsTold() throws IOException
    {
        Launcher launcher = new SLURMLauncher(config(dir, null), slurm("n[1-2]", "4(x2)", "2", "8"));
        Path hosts = file("hosts", "x\ny\n");

        String notice = stderrOf(() -> assertEquals(List.of("n1", "n2"), launcher.nodes(hosts.toString(), 1).hostnames()));

        assertTrue(notice.contains("-hostfile") && notice.contains(hosts.toString()) && notice.contains("ignored") && notice.contains("SLURM"), notice);
    }

    @Test
    void noHostfileUnderASchedulerAndAHostfileWithoutOneSayNothing() throws IOException
    {
        Launcher slurm = new SLURMLauncher(config(dir, null), slurm("n[1-2]", "4(x2)", "2", "8"));
        Launcher manual = new ManualLauncher(config(dir, null), Map.of());
        Path hosts = file("hosts", "x\ny\n");

        assertEquals("", stderrOf(() -> slurm.nodes(null, 1)));
        assertEquals("", stderrOf(() -> manual.nodes(hosts.toString(), 1)));
    }
}
