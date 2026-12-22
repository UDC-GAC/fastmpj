package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FMPJTest
{
    private static final List<String> SUBCOMMANDS = List.of("run", "exec", "killjobs", "daemon", "stop", "scan", "boot", "allexit", "trace", "help");

    /** What a call of {@link FMPJ#execute} returned and wrote. */
    private static final class Outcome
    {
        int exitCode;
        String out;
        String err;
    }

    /** The commands print to the standard output, so it is replaced for the call, as well as the streams that are given. */
    private static Outcome execute(String... args)
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        Outcome outcome = new Outcome();
        PrintStream original = System.out;

        try(PrintStream o = new PrintStream(out, true, StandardCharsets.UTF_8); PrintStream e = new PrintStream(err, true, StandardCharsets.UTF_8))
        {
            System.setOut(o);
            outcome.exitCode = FMPJ.execute(args, o, e);
        }
        finally
        {
            System.setOut(original);
        }

        outcome.out = out.toString(StandardCharsets.UTF_8);
        outcome.err = err.toString(StandardCharsets.UTF_8);
        return outcome;
    }

    @Test
    void theExitCodesAreTheOnesOfTheDocumentation()
    {
        assertEquals(1, new FMPJRuntimeException("failed").exitCode());
        assertEquals(2, new FMPJUsageException("wrong").exitCode());
        assertEquals(3, new FMPJConfigException("invalid").exitCode());
        assertTrue(new FMPJUsageException("wrong") instanceof FMPJRuntimeException);
        assertTrue(new FMPJConfigException("invalid") instanceof FMPJRuntimeException);
    }

    @Test
    void withoutACommandItIsAUsageError()
    {
        Outcome outcome = execute();

        assertEquals(2, outcome.exitCode);
        assertEquals("", outcome.out);
        assertTrue(outcome.err.contains("Usage: FMPJ <command>"), outcome.err);

        for(String subcommand : SUBCOMMANDS)
            assertTrue(outcome.err.contains(subcommand), subcommand + " is not listed\n" + outcome.err);
    }

    @Test
    void anUnknownCommandIsAUsageError()
    {
        Outcome outcome = execute("fly", "-h");

        assertEquals(2, outcome.exitCode);
        assertTrue(outcome.err.contains("Unknown command 'fly'"), outcome.err);
    }

    @ParameterizedTest
    @ValueSource(strings = {"run", "exec", "killjobs", "daemon", "stop", "scan", "boot", "allexit", "trace", "help"})
    void everyCommandShowsItsHelpOnTheStandardOutput(String subcommand)
    {
        for(String option : new String[] {"-h", "--help"})
        {
            Outcome outcome = execute(subcommand, option);

            assertEquals(0, outcome.exitCode, outcome.err);
            assertEquals("", outcome.err);
            assertTrue(outcome.out.startsWith("Usage: fmpj"), outcome.out);
        }
    }

    @Test
    void theHelpOfEveryCommandMentionsEveryOptionItAccepts()
    {
        for(CommandSpec spec : FMPJ.specs())
        {
            String help = execute(subcommandOf(spec), "-h").out;

            assertTrue(help.startsWith("Usage: " + spec.name()), help);

            for(OptionSpec option : spec.options())
            {
                assertTrue(help.contains("\n  -" + option.name()), spec.name() + " does not document -" + option.name() + "\n" + help);

                for(String abbreviation : option.abbreviations())
                    assertTrue(help.contains("-" + abbreviation), spec.name() + " does not mention -" + abbreviation + "\n" + help);

                for(String alias : option.aliases())
                    assertTrue(help.contains("-" + alias), spec.name() + " does not mention -" + alias + "\n" + help);
            }
        }
    }

    @Test
    void theHelpHasNoBrokenPaths()
    {
        for(String subcommand : SUBCOMMANDS)
        {
            String help = execute(subcommand, "-h").out;

            assertFalse(help.contains("FMPJ_HOMEC:"), help);
            assertFalse(help.contains("$FMPJ_HOME"), help);
            assertFalse(help.contains("\t"), help);
        }
    }

    @Test
    void theGeneralHelpListsEveryCommand()
    {
        Outcome outcome = execute("help");

        assertEquals(0, outcome.exitCode);

        for(CommandSpec spec : FMPJ.specs())
            assertTrue(outcome.out.contains("  " + spec.name() + " "), spec.name() + " is not listed\n" + outcome.out);
    }

    @Test
    void everyCommandHasADifferentName()
    {
        assertEquals(FMPJ.specs().size(), FMPJ.specs().stream().map(CommandSpec::name).distinct().count());
        assertEquals(SUBCOMMANDS.size(), FMPJ.specs().size());
    }

    @Test
    void aUsageErrorIsALineThatSaysWhereTheHelpIs()
    {
        Outcome outcome = execute("scan", "--bogus");

        assertEquals(2, outcome.exitCode);
        assertEquals("", outcome.out);
        assertEquals("fmpjdscan: unknown option '--bogus'\nTry 'fmpjdscan -h' for more information.\n", outcome.err.replace("\r\n", "\n"));
    }

    @Test
    void aWrongValueNamesTheOptionAndTheValue()
    {
        Outcome outcome = execute("stop", "-port", "80");

        assertEquals(2, outcome.exitCode);
        assertTrue(outcome.err.startsWith("fmpjdexit: invalid value '80' for -port (expected a port number between 1025 and 65535)"), outcome.err);
    }

    private static String subcommandOf(CommandSpec spec)
    {
        return SUBCOMMANDS.get(FMPJ.specs().indexOf(spec));
    }
}
