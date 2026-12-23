package es.udc.gac.fastmpj.runtime.cli;

import java.util.List;

import es.udc.gac.fastmpj.runtime.FMPJUsageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandParserTest
{
    private static final CommandSpec TOOL = CommandSpec.of("tool", "Tools", "Do something", "[OPTIONS]")
            .option(OptionSpec.integer("num", "n", 1, "Main", "Count").abbreviation("n"))
            .option(OptionSpec.port("port", "Main", "Port").abbreviation("p"))
            .option(OptionSpec.string("hostfile", "file", "Main", "Hosts").alias("machinefile"))
            .option(OptionSpec.flag("verbose", "Main", "More output"))
            .option(OptionSpec.choice("bind", List.of("none", "core"), "Main", "Binding"))
            .option(OptionSpec.keyValue("env", "name=value", "Main", "Variable").repeatable());

    private static final CommandSpec LAUNCHER = CommandSpec.of("launch", "Jobs", "Launch", "[OPTIONS] -class <class> [ARGS]")
            .option(OptionSpec.integer("np", "n", 1, "Main", "Processes").abbreviation("n"))
            .option(OptionSpec.string("cp", "path", "Main", "Class path").alias("classpath").repeatable())
            .option(OptionSpec.string("class", "class", "Main", "Class to run"))
            .option(OptionSpec.string("jar", "jar", "Main", "Jar to run"))
            .endsWithAnyOf("class", "jar");

    private static CommandLine tool(String... args)
    {
        return CommandParser.parse(TOOL, args);
    }

    private static String error(CommandSpec spec, String... args)
    {
        return assertThrows(FMPJUsageException.class, () -> CommandParser.parse(spec, args)).getMessage();
    }

    @Test
    void anEmptyLineHasNothing()
    {
        CommandLine line = tool();

        assertFalse(line.has("num"));
        assertNull(line.value("num"));
        assertEquals(7, line.integer("num", 7));
        assertEquals(List.of(), line.values("env"));
        assertFalse(line.helpRequested() || line.versionRequested());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-num", "--num", "-n", "--n"})
    void everyNameOfAnOptionWithValueWorks(String name)
    {
        assertEquals(4, tool(name, "4").integer("num", 0));
    }

    @Test
    void theValueCanFollowAnEqualsSignInTheLongForm()
    {
        assertEquals(4, tool("--num=4").integer("num", 0));
        assertEquals("a=b", tool("--hostfile=a=b").value("hostfile"));
        assertEquals("", tool("--hostfile=").value("hostfile"));
    }

    @Test
    void anAliasIsTheSameOptionAsItsName()
    {
        assertEquals("hosts", tool("-machinefile", "hosts").value("hostfile"));
    }

    @Test
    void aFlagIsThereOrNot()
    {
        assertTrue(tool("-verbose").has("verbose"));
        assertFalse(tool().has("verbose"));
        assertTrue(error(TOOL, "--verbose=yes").contains("--verbose"));
    }

    @Test
    void theLastValueWinsUnlessTheOptionIsRepeatable()
    {
        assertEquals(3, tool("-num", "2", "-num", "3").integer("num", 0));
        assertEquals(List.of("A=1", "B=2"), tool("-env", "A=1", "-env", "B=2").values("env"));
    }

    @Test
    void aValueThatLooksLikeAnOptionIsTakenAsTheValue()
    {
        assertTrue(error(TOOL, "-num", "-3").contains("'-3'"));
        assertEquals("-file", tool("-hostfile", "-file").value("hostfile"));
    }

    @Test
    void anOptionAtTheEndNeedsItsValue()
    {
        assertEquals("option '-port' needs a value", error(TOOL, "-port"));
        assertEquals("option '--num' needs a value", error(TOOL, "-verbose", "--num"));
    }

    @Test
    void numbersAreValidated()
    {
        assertEquals("invalid value 'abc' for -num (expected a whole number of at least 1)", error(TOOL, "-num", "abc"));
        assertTrue(error(TOOL, "-num", "0").contains("'0'"));
        assertTrue(error(TOOL, "-num", "99999999999999999999").contains("'99999999999999999999'"));
        assertTrue(error(TOOL, "-num", "1.5").contains("'1.5'"));
        assertTrue(error(TOOL, "--num=x").contains("--num"));
    }

    @Test
    void portsAreValidated()
    {
        assertEquals(1025, tool("-port", "1025").integer("port", 0));
        assertEquals(65535, tool("-p", "65535").integer("port", 0));
        assertEquals("invalid value '1024' for -port (expected a port number between 1025 and 65535)", error(TOOL, "-port", "1024"));
        assertTrue(error(TOOL, "-p", "65536").contains("-p"));
        assertTrue(error(TOOL, "-port", "http").contains("'http'"));
    }

    @Test
    void aChoiceHasToBeOneOfTheWords()
    {
        assertEquals("core", tool("-bind", "core").value("bind"));
        assertEquals("invalid value 'socket' for -bind (expected one of: none, core)", error(TOOL, "-bind", "socket"));
    }

    @Test
    void aKeyValueNeedsANameAndMayLeaveOutTheValue()
    {
        assertEquals("A=b=c", tool("-env", "A=b=c").value("env"));
        assertEquals("B=", tool("-env", "B=").value("env"));
        assertEquals("NOVALUE", tool("-env", "NOVALUE").value("env"));
        assertTrue(error(TOOL, "-env", "").contains("''"));
        assertTrue(error(TOOL, "-env", "=x").contains("'=x'"));
    }

    @Test
    void whatIsNotDeclaredIsAnError()
    {
        assertEquals("unknown option '--bogus'", error(TOOL, "--bogus"));
        assertEquals("unknown option '-np=2'", error(TOOL, "-np=2"));
        assertEquals("unexpected argument 'file'", error(TOOL, "file"));
        assertEquals("unexpected argument '-'", error(TOOL, "-"));
    }

    @Test
    void helpAndVersionStopTheParsingAtOnce()
    {
        assertTrue(tool("-h").helpRequested());
        assertTrue(tool("--help", "--bogus").helpRequested());
        assertTrue(tool("-num", "2", "-h", "-port").helpRequested());

        for(String name : List.of("-v", "-V", "--version"))
            assertTrue(tool(name).versionRequested());

        // An error that comes before them is still an error
        assertTrue(error(TOOL, "--bogus", "-h").contains("--bogus"));
    }

    @Test
    void aLauncherPassesWhatItDoesNotKnowToTheJvm()
    {
        CommandLine line = CommandParser.parse(LAUNCHER, new String[] {"-np", "2", "-Xmx1g", "-Dfoo=bar", "--add-opens=a/b=ALL-UNNAMED", "-class", "App"});

        assertEquals(List.of("-Xmx1g", "-Dfoo=bar", "--add-opens=a/b=ALL-UNNAMED"), line.jvmArguments());
        assertEquals("App", line.value("class"));
        assertEquals(2, line.integer("np", 0));
    }

    @Test
    void everythingAfterTheApplicationBelongsToIt()
    {
        CommandLine line = CommandParser.parse(LAUNCHER, new String[] {"-class", "App", "x", "-np", "9", "-h", "--bogus", "-class", "Other", "a b"});

        assertEquals("App", line.value("class"));
        assertEquals(List.of("x", "-np", "9", "-h", "--bogus", "-class", "Other", "a b"), line.applicationArguments());
        assertFalse(line.has("np") || line.helpRequested());
        assertEquals(List.of(), line.jvmArguments());
    }

    @Test
    void aJarEndsTheOptionsLikeAClass()
    {
        CommandLine line = CommandParser.parse(LAUNCHER, new String[] {"-jar", "app.jar", "-class", "x"});

        assertEquals("app.jar", line.value("jar"));
        assertFalse(line.has("class"));
        assertEquals(List.of("-class", "x"), line.applicationArguments());
    }

    @Test
    void theClassPathOfALauncherAddsUp()
    {
        CommandLine line = CommandParser.parse(LAUNCHER, new String[] {"-cp", "a.jar", "-classpath", "b.jar", "-class", "App"});

        assertEquals(List.of("a.jar", "b.jar"), line.values("cp"));
    }

    @Test
    void aWordBeforeTheApplicationOfALauncherIsAnError()
    {
        assertEquals("unexpected argument 'App' before the application (-class or -jar)", error(LAUNCHER, "-np", "2", "App"));
    }

    @Test
    void aLauncherStillValidatesItsOwnOptions()
    {
        assertTrue(error(LAUNCHER, "-np", "x", "-class", "App").contains("'x'"));
        assertEquals("option '-class' needs a value", error(LAUNCHER, "-class"));
    }

    @Test
    void anOptionCannotBeDeclaredTwice()
    {
        CommandSpec spec = CommandSpec.of("x", "c", "p", "[OPTIONS]").option(OptionSpec.flag("a", "g", "d"));

        assertThrows(IllegalArgumentException.class, () -> spec.option(OptionSpec.flag("b", "g", "d").abbreviation("a")));
    }
}
