package es.udc.gac.fastmpj.runtime.cli;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpFormatterTest
{
    private static final CommandSpec SPEC = CommandSpec.of("tool", "Tools", "Do something useful with the machines", "[OPTIONS] [FILE]")
            .note("This paragraph is long enough to need more than one line, because the help is written for a terminal of eighty columns.")
            .option(OptionSpec.integer("num", "n", 1, "Placement", "Number of things (default: 1)").abbreviation("n"))
            .option(OptionSpec.string("hostfile", "file", "Placement", "File with the machines").alias("machinefile"))
            .option(OptionSpec.choice("bind", List.of("none", "core"), "Placement", "Binding policy (default: none)"))
            .option(OptionSpec.keyValue("environment-variable", "name=value", "Environment", "Set a variable in the processes").abbreviation("e"))
            .option(OptionSpec.flag("verbose", "Environment", "A description that is so long that it has to continue on the next line of the help").abbreviation("vb"));

    private static final String HELP = HelpFormatter.format(SPEC);

    @Test
    void itStartsWithTheUsage()
    {
        assertTrue(HELP.startsWith("Usage: tool [OPTIONS] [FILE]\n\nDo something useful with the machines.\n"), HELP);
    }

    @Test
    void everyOptionIsListedWithItsValueAndItsDescription()
    {
        for(String line : List.of("  -num <n>", "  -hostfile <file>", "  -bind <none|core>", "  -verbose", "  -h, --help", "  -v, --version"))
            assertTrue(HELP.contains(line), line + " is missing\n" + HELP);

        assertTrue(HELP.contains("Number of things (default: 1)"), HELP);
        assertTrue(HELP.contains("File with the machines (alias: -machinefile)"), HELP);
    }

    @Test
    void optionsAreGroupedInTheOrderTheyAreDeclared()
    {
        int placement = HELP.indexOf("\nPlacement\n"), environment = HELP.indexOf("\nEnvironment\n"), general = HELP.indexOf("\nGeneral\n");

        assertTrue(0 < placement && placement < environment && environment < general, HELP);
    }

    @Test
    void descriptionsAlignInOneColumn()
    {
        assertTrue(HELP.contains("  -num <n>                Number of things"), HELP);
        assertTrue(HELP.contains("  -hostfile <file>        File with the machines"), HELP);
    }

    @Test
    void aLongLabelLeavesTheDescriptionToTheNextLine()
    {
        assertTrue(HELP.contains("  -environment-variable <name=value>\n                          Set a variable in the processes\n"), HELP);
    }

    @Test
    void textIsWrappedAndNeverUsesTabsOrBoxes()
    {
        assertFalse(HELP.contains("\t"));
        assertFalse(HELP.contains("####"));
        assertTrue(HELP.lines().allMatch(line -> line.length() <= HelpFormatter.WIDTH), HELP);
        assertTrue(HELP.contains("it has to\n" + " ".repeat(26) + "continue on the next line of the help\n"), HELP);
    }

    @Test
    void abbreviationsAreListedOnceAtTheEnd()
    {
        assertTrue(HELP.contains("Aliases: -n, -e, -vb are shortened forms of -num, -environment-variable,\n-verbose.\n"), HELP);
        assertFalse(HELP.contains("(alias: -n"), HELP);
    }

    @Test
    void anAliasIsAddedInsideTheParenthesesOfTheDefault()
    {
        String help = HelpFormatter.format(CommandSpec.of("t", "c", "Purpose", "[OPTIONS]")
                .option(OptionSpec.string("hostfile", "file", "g", "Nodes (default: machines)").alias("machinefile")));

        assertTrue(help.contains("Nodes (default: machines; alias: -machinefile)"), help);
    }

    @Test
    void oneAbbreviationIsAShortenedFormAndNotMany()
    {
        String help = HelpFormatter.format(CommandSpec.of("t", "c", "Purpose", "[OPTIONS]")
                .option(OptionSpec.port("port", "g", "Port").abbreviation("p")));

        assertTrue(help.contains("Aliases: -p is a shortened form of -port."), help);
    }

    @Test
    void aLongExitStatusIsWrapped()
    {
        String help = HelpFormatter.format(CommandSpec.of("t", "c", "Purpose", "[OPTIONS]")
                .exitStatus("0 the daemon is running, 1 it is not, 2 usage error, 3 the query failed (for example, unknown host)"));

        assertTrue(help.lines().allMatch(line -> line.length() <= HelpFormatter.WIDTH), help);
        assertTrue(help.contains("3 the query\nfailed (for example, unknown host)."), help);
    }

    @Test
    void aCommandWithoutAbbreviationsHasNoAliasesParagraph()
    {
        assertFalse(HelpFormatter.format(CommandSpec.of("t", "c", "Purpose", "[OPTIONS]").option(OptionSpec.flag("a", "g", "d"))).contains("Aliases:"));
    }

    @Test
    void theExitStatusAndTheDocumentationEndTheHelp()
    {
        assertTrue(HELP.contains("\nExit status: 0 success, 1 failure, 2 usage error, 3 configuration error.\n"), HELP);
        assertTrue(HELP.endsWith("Documentation: " + HelpFormatter.DOCUMENTATION + "\n"), HELP);
    }

    @Test
    void aCommandCanReplaceTheExitStatus()
    {
        String help = HelpFormatter.format(CommandSpec.of("t", "c", "Purpose", "[OPTIONS]").exitStatus("0 runs, 1 does not"));

        assertTrue(help.contains("\nExit status: 0 runs, 1 does not.\n"), help);
    }

    @Test
    void theGeneralHelpListsEveryCommandUnderItsCategory()
    {
        CommandSpec one = CommandSpec.of("first", "Jobs", "Run the first thing", "[OPTIONS]");
        CommandSpec two = CommandSpec.of("second", "Daemons", "Run the second thing", "[OPTIONS]");
        CommandSpec three = CommandSpec.of("third", "Jobs", "Run the third thing", "[OPTIONS]");

        String help = HelpFormatter.formatCommands(List.of(one, two, three));

        assertEquals("FastMPJ commands\n\nJobs\n  first                   Run the first thing\n  third                   Run the third thing\n\n"
                + "Daemons\n  second                  Run the second thing\n\nRun a command with -h to see its options.\n"
                + "Documentation: " + HelpFormatter.DOCUMENTATION + "\n", help);
    }
}
