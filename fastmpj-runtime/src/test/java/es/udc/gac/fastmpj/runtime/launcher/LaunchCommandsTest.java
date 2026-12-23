package es.udc.gac.fastmpj.runtime.launcher;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LaunchCommandsTest
{
    @TempDir
    Path tmp;

    @Test
    void argumentsGetThePortAtTheEnd()
    {
        assertEquals("-Xmx1G -cp a.jar Main daemon -p 11030", LaunchCommands.arguments("-Xmx1G -cp a.jar Main daemon", 11030));
    }

    @Test
    void withoutArgumentsThereIsOnlyThePort()
    {
        assertEquals("-p 11030", LaunchCommands.arguments(null, 11030));
    }

    @Test
    void optionsAreSplitBySpaces()
    {
        assertEquals(List.of("--kill-on-bad-exit", "--immediate", "--quiet"), LaunchCommands.splitOptions("--kill-on-bad-exit --immediate --quiet"));
        assertEquals(List.of("-o", "x"), LaunchCommands.splitOptions("  -o   x "));
    }

    @Test
    void noOptionsAreNoTokens()
    {
        assertEquals(List.of(), LaunchCommands.splitOptions(null));
        assertEquals(List.of(), LaunchCommands.splitOptions(""));
        assertEquals(List.of(), LaunchCommands.splitOptions("   "));
    }

    @Test
    void nodeListSkipsTheMachinesThatAreNotLaunched()
    {
        assertEquals("n1,n3", LaunchCommands.nodeList(new String[] { "n1", null, "n3", null }));
        assertEquals("n1", LaunchCommands.nodeList(new String[] { null, "n1" }));
        assertEquals("", LaunchCommands.nodeList(new String[] { null, null }));
        assertEquals("", LaunchCommands.nodeList(new String[0]));
    }

    @Test
    void srunStartsOneTaskOnEachNode()
    {
        assertEquals(List.of("srun", "--kill-on-bad-exit", "--immediate", "--quiet", "--nodes", "3", "--ntasks", "3", "--nodelist", "n1,n2,n3",
                "/jdk/bin/java", "-Xmx1G", "-cp", "a.jar", "Main", "daemon", "-p", "11030"),
                LaunchCommands.srun("srun", "--kill-on-bad-exit --immediate --quiet", new String[] { "n1", "n2", "n3" }, "/jdk/bin/java", "-Xmx1G -cp a.jar Main daemon -p 11030"));
    }

    @Test
    void srunCountsOnlyTheNodesThatAreLaunched()
    {
        List<String> command = LaunchCommands.srun("srun", null, new String[] { null, "n2", null, "n4" }, "java", "-p 1");

        assertEquals(List.of("srun", "--nodes", "2", "--ntasks", "2", "--nodelist", "n2,n4", "java", "-p", "1"), command);
    }

    @Test
    void srunWithOneNode()
    {
        assertEquals(List.of("srun", "--nodes", "1", "--ntasks", "1", "--nodelist", "n7", "java", "-p", "1"),
                LaunchCommands.srun("srun", "", new String[] { "n7" }, "java", "-p 1"));
    }

    @Test
    void qrshRunsTheDaemonCommandInOneArgument()
    {
        assertEquals(List.of("qrsh", "-inherit", "node1", "export A=1;java -p 11030"), LaunchCommands.qrsh("qrsh", "-inherit", "node1", "export A=1;java -p 11030"));
    }

    @Test
    void qrshWithoutOptions()
    {
        assertEquals(List.of("qrsh", "node1", "cmd"), LaunchCommands.qrsh("qrsh", null, "node1", "cmd"));
    }

    @Test
    void unixDaemonCommandWithEverything()
    {
        assertEquals("export FMPJ_HOME=/opt/fmpj;export JAVA_HOME=/jdk;export DISPLAY=:0;/jdk/bin/java -Djava.library.path=/opt/fmpj/lib -Xms64M -Xmx512M"
                + " -cp /opt/fmpj/lib/mpj.jar:/opt/fmpj/lib/runtime.jar es.udc.Main daemon -p 11030",
                LaunchCommands.unixDaemonCommand("/opt/fmpj", "/jdk", ":0", "/jdk/bin/java", "/opt/fmpj/lib", "-Xms64M -Xmx512M",
                        "/opt/fmpj/lib/mpj.jar:/opt/fmpj/lib/runtime.jar", "es.udc.Main daemon", 11030));
    }

    @Test
    void unixDaemonCommandWithoutJavaHomeOrDisplay()
    {
        assertEquals("export FMPJ_HOME=/opt/fmpj;java -Djava.library.path=/opt/fmpj/lib -Xmx1G -cp a.jar Main daemon -p 1",
                LaunchCommands.unixDaemonCommand("/opt/fmpj", null, null, "java", "/opt/fmpj/lib", "-Xmx1G", "a.jar", "Main daemon", 1));
    }

    @Test
    void unixDaemonCommandQuotesWhatTheShellWouldSplit()
    {
        assertEquals("export FMPJ_HOME='/my fmpj';export JAVA_HOME='/my jdk';'/my jdk/bin/java' -Djava.library.path='/my fmpj/lib' -Xmx1G"
                + " -cp '/my fmpj/lib/a.jar:/my fmpj/lib/b.jar' Main daemon -p 1",
                LaunchCommands.unixDaemonCommand("/my fmpj", "/my jdk", null, "/my jdk/bin/java", "/my fmpj/lib", "-Xmx1G", "/my fmpj/lib/a.jar:/my fmpj/lib/b.jar", "Main daemon", 1));
    }

    @Test
    void unixDaemonCommandQuotesTheDisplayAndTheLibraryPath()
    {
        assertEquals("export FMPJ_HOME=/h;export DISPLAY='host name:0';java -Djava.library.path='/a b/lib' -Xmx1G -cp c.jar Main daemon -p 1",
                LaunchCommands.unixDaemonCommand("/h", null, "host name:0", "java", "/a b/lib", "-Xmx1G", "c.jar", "Main daemon", 1));
    }

    @Test
    void unixDaemonCommandRunsInARealShellWithPathsThatHaveSpaces() throws Exception
    {
        assumeTrue(new File("/bin/sh").canExecute());

        Path dir = Files.createDirectories(tmp.resolve("my fmpj ' dir"));
        Path java = dir.resolve("java");

        Files.writeString(java, "#!/bin/sh\nprintf '%s\\n' \"$FMPJ_HOME\" \"$JAVA_HOME\" \"$@\"\n");
        assertTrue(java.toFile().setExecutable(true));

        String command = LaunchCommands.unixDaemonCommand(dir.toString(), dir.toString(), null, java.toString(), dir + "/lib", "-Xms64M -Xmx512M", dir + "/a.jar:" + dir + "/b.jar", "Main daemon", 11030);
        Process process = new ProcessBuilder("sh", "-c", command).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertEquals(0, process.waitFor());
        assertEquals(List.of(dir.toString(), dir.toString(), "-Djava.library.path=" + dir + "/lib", "-Xms64M", "-Xmx512M", "-cp", dir + "/a.jar:" + dir + "/b.jar", "Main", "daemon", "-p", "11030"),
                List.of(output.split("\n")));
    }

    @Test
    void theCommandForALoginShellIsRunByShWhateverThatShellIs()
    {
        assertEquals("exec /bin/sh -c 'a b;c'", LaunchCommands.forLoginShell("a b;c"));
        // Quotes, backslashes and "!" mean something inside single quotes to csh or fish, so they go outside them
        assertEquals("exec /bin/sh -c 'a'\\''b'\\\\'c'\\!''", LaunchCommands.forLoginShell("a'b\\c!"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sh", "bash", "zsh", "csh", "tcsh", "fish"})
    void theCommandReachesShUnchangedThroughTheLoginShell(String loginShell) throws Exception
    {
        assumeTrue(new File("/bin/" + loginShell).canExecute() || new File("/usr/bin/" + loginShell).canExecute(), loginShell + " is not installed");

        Path dir = Files.createDirectories(tmp.resolve("a b ' ! $x \\ ;&\"dir"));
        Path java = dir.resolve("java");

        Files.writeString(java, "#!/bin/sh\nprintf '%s\\n' \"$FMPJ_HOME\" \"$@\"\n");
        assertTrue(java.toFile().setExecutable(true));

        String command = LaunchCommands.unixDaemonCommand(dir.toString(), null, null, java.toString(), dir + "/lib", "-Xmx1G", "c.jar", "Main", 1);
        Process process = new ProcessBuilder(loginShell, "-c", LaunchCommands.forLoginShell(command)).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertEquals(0, process.waitFor());
        assertEquals(List.of(dir.toString(), "-Djava.library.path=" + dir + "/lib", "-Xmx1G", "-cp", "c.jar", "Main", "-p", "1"),
                List.of(output.split("\n")));
    }

    @Test
    void cscriptPassesTheJobAsSwitches()
    {
        assertEquals(List.of("C:\\Windows\\system32\\cscript.exe", "C:\\fmpj\\bin\\wmi.vbs", "/Command:C:\\jdk\\bin\\java.exe",
                "/Class:es.udc.Main daemon -p 11030", "/Hostname:win1", "//Nologo"),
                LaunchCommands.cscript("C:\\Windows\\system32\\cscript.exe", "C:\\fmpj\\bin\\wmi.vbs", "//Nologo", "win1", "C:\\jdk\\bin\\java.exe", "es.udc.Main daemon", "-p 11030"));
    }

    @Test
    void cscriptWithoutOptions()
    {
        assertEquals(List.of("cscript.exe", "w.vbs", "/Command:java", "/Class:Main -p 1", "/Hostname:h"),
                LaunchCommands.cscript("cscript.exe", "w.vbs", null, "h", "java", "Main", "-p 1"));
    }

    @Test
    void sshUnixPassesTheRemoteCommandAsOneArgument()
    {
        assertEquals(List.of("ssh", "-o", "BatchMode=yes", "node1", "exec 3<&0;java -p 1 &"),
                LaunchCommands.ssh("ssh", "-o BatchMode=yes", "node1", "exec 3<&0;java -p 1 &"));
    }

    @Test
    void sshWithoutOptions()
    {
        assertEquals(List.of("ssh", "node1", "cmd"), LaunchCommands.ssh("ssh", null, "node1", "cmd"));
    }

    @Test
    void sshWindowsEscapesTheQuotesOfTheShellCommand()
    {
        assertEquals(List.of("ssh", "win1", "cmd.exe /c \\\"cd C:\\fmpj&&set \\\"FMPJ_HOME=C:\\fmpj\\\"&&java -p 1\\\""),
                LaunchCommands.sshWindows("ssh", null, "win1", "cmd.exe", "C:\\fmpj", "set \"FMPJ_HOME=C:\\fmpj\"", "java", "-p 1"));
    }

    @Test
    void sshWindowsKeepsTheOptionsBeforeTheMachine()
    {
        List<String> command = LaunchCommands.sshWindows("ssh", "-p 2222", "win1", "cmd.exe", "C:\\x", "set A=1", "java", "-p 1");

        assertEquals(List.of("ssh", "-p", "2222", "win1"), command.subList(0, 4));
    }
}
