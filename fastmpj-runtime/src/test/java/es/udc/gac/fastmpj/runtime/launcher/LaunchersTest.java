package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.config;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.gridEngine;
import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.slurm;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The choice of the bootstrap method, from a configuration and an environment that the caller gives: nothing is read from the
 * process, and nothing is remembered between two choices.
 */
class LaunchersTest
{
    @TempDir
    Path dir;

    private Launcher select(String bootstrap, Map<String, String> env) throws IOException
    {
        return Launchers.select(config(dir, bootstrap), env);
    }

    private String refusal(String bootstrap, Map<String, String> env) throws IOException
    {
        FMPJConfig config = config(dir, bootstrap);

        return assertThrows(FMPJConfigException.class, () -> Launchers.select(config, env)).getMessage();
    }

    @Test
    void manualIsAlwaysAvailableAndDoesNotStartDaemons() throws IOException
    {
        Launcher launcher = select("manual", Map.of());

        assertEquals("Manual", launcher.toString());
        assertFalse(launcher.startsDaemons());
        assertFalse(launcher.isScheduler());
    }

    @Test
    void slurmIsChosenWhenItsVariablesAreThere() throws IOException
    {
        Launcher launcher = select("slurm", slurm("n[1-2]", "2(x2)", "2", "4"));

        assertEquals("SLURM", launcher.toString());
        assertTrue(launcher.isScheduler());
        assertTrue(launcher.startsDaemons());
    }

    @Test
    void slurmWithoutItsVariablesIsRefusedAndSaysWhy() throws IOException
    {
        assertEquals("FastMPJ Runtime was unable to select <slurm> as an available bootstrap method in this system:\n"
                + "\t- SLURM was selected but the $SLURM_JOBID/$SLURM_JOB_ID environment variable is not set. Are you running your job under the SLURM job scheduler?",
                refusal("slurm", Map.of()));
    }

    @Test
    void gridEngineIsChosenWhenItsVariablesAreThere() throws IOException
    {
        Launcher launcher = select("ge", gridEngine(dir.resolve("pe"), 1, 4));

        assertEquals("GRID_ENGINE", launcher.toString());
        assertTrue(launcher.isScheduler());
        assertEquals("GRID_ENGINE", select("grid_engine", gridEngine(dir.resolve("pe"), 1, 4)).toString());
    }

    @Test
    void gridEngineWithoutItsVariablesIsRefusedAndSaysWhy() throws IOException
    {
        assertTrue(refusal("ge", Map.of()).contains("$SGE_ROOT"), "the first variable that is missing is named");
    }

    @Test
    void torqueWithoutItsVariablesIsRefusedAndSaysWhy() throws IOException
    {
        assertTrue(refusal("pbs", Map.of()).contains("$PBS_ENVIRONMENT"));
        assertTrue(refusal("torque", Map.of()).contains("$PBS_ENVIRONMENT"));
    }

    @Test
    void wmiIsRefusedOutsideWindows() throws IOException
    {
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("os.name").toLowerCase().contains("windows"));

        assertTrue(refusal("wmi", Map.of()).contains("only available on Windows"));
    }

    @Test
    void autoPrefersGridEngineToSlurm() throws IOException
    {
        Map<String, String> env = new HashMap<>(slurm("n[1-2]", "2(x2)", "2", "4"));
        env.putAll(gridEngine(dir.resolve("pe"), 1, 4));

        assertEquals("GRID_ENGINE", select("auto", env).toString());
    }

    @Test
    void autoFindsSlurmWhenItIsTheOnlySchedulerThere() throws IOException
    {
        assertEquals("SLURM", select("auto", slurm("n[1-2]", "2(x2)", "2", "4")).toString());
    }

    @Test
    void aValueThatIsNoMethodIsTakenAsAuto() throws IOException
    {
        assertEquals("SLURM", select("something-else", slurm("n[1-2]", "2(x2)", "2", "4")).toString());
    }

    @Test
    void theChoiceDoesNotRememberTheEnvironmentOfAnotherChoice() throws IOException
    {
        Launcher first = select("slurm", slurm("a[1-2]", "1(x2)", "2", "2"));
        Launcher second = select("slurm", slurm("b[1-3]", "1(x3)", "3", "3"));

        assertNotSame(first, second);
        assertEquals(java.util.List.of("a1:1", "a2:1"), LauncherTestSupport.describe(first.discover(null, 1).machines()));
        assertEquals(java.util.List.of("b1:1", "b2:1", "b3:1"), LauncherTestSupport.describe(second.discover(null, 1).machines()));
    }

    @Test
    void sshIsChosenWhenTheCommandWorks() throws IOException
    {
        org.junit.jupiter.api.Assumptions.assumeTrue(sshWorks(), "there is no ssh on this machine");

        Launcher launcher = select("ssh", Map.of());

        assertEquals("SSH", launcher.toString());
        assertFalse(launcher.isScheduler());
        assertTrue(launcher.startsDaemons());
    }

    private static boolean sshWorks()
    {
        try
        {
            return new ProcessBuilder("ssh", "-V").redirectErrorStream(true).start().waitFor() == 0;
        }
        catch(IOException | InterruptedException e)
        {
            return false;
        }
    }
}
