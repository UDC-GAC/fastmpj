package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static es.udc.gac.fastmpj.runtime.launcher.LauncherTestSupport.config;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Windows takes about twenty seconds to say that it cannot reach WMI on a machine whose firewall blocks it, and the boot gives up on a daemon
 * after nine, so the user would only see "Timeout Exceeded". What WMI does is the most likely cause, and the hint says what to do about it.
 */
class WMILauncherHintTest
{
    @TempDir
    Path dir;

    @Test
    void aDaemonThatDoesNotAnswerGetsTheLikelyCauseAndTheCommandThatFixesIt() throws IOException
    {
        String hint = new WMILauncher(config(dir, null), Map.of()).timeoutHint();

        assertTrue(hint.contains("firewall"), hint);
        assertTrue(hint.contains("Enable-NetFirewallRule -DisplayGroup \"Windows Management Instrumentation (WMI)\""), hint);
    }

    @Test
    void theHintSaysHowToSeeTheExactError() throws IOException
    {
        String hint = new WMILauncher(config(dir, null), Map.of()).timeoutHint();

        assertTrue(hint.contains("fmpjd.vbs /Hostname:"), hint);
    }

    @Test
    void theScriptIsRunWithoutTheBannerOfCscriptWhichWouldBePartOfTheErrorThatTheUserReads() throws IOException
    {
        WMILauncher launcher = new WMILauncher(config(dir, null), Map.of());

        java.util.List<String> command = launcher.cscriptCommand("win2", 11030);

        assertTrue(command.contains("//Nologo"), command.toString());
        assertTrue(command.contains("/Hostname:win2"), command.toString());
        assertTrue(command.stream().anyMatch(a -> a != null && a.startsWith("/Class:") && a.endsWith("-p 11030")), command.toString());
    }

    @Test
    void theHintIsWrittenForTheMachineThatTheLineNames() throws IOException
    {
        // The line that says it already starts with the machine ("win2: Starting fmpjd in port ..."), so the hint refers to it as "that machine"
        assertTrue(new WMILauncher(config(dir, null), Map.of()).timeoutHint().contains("that machine"));
    }
}
