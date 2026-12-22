package es.udc.gac.fastmpj.runtime.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RemoteQuotingTest
{
    /* Independent model of how a Windows program splits its command line (the rules of the Microsoft C
     * runtime): 2n backslashes and a quote are n backslashes and a quote that opens or closes a quoted
     * part, 2n+1 backslashes and a quote are n backslashes and a literal quote, and the backslashes
     * that are not followed by a quote are literal.
     */
    private static List<String> splitCommandLine(String line)
    {
        List<String> args = new ArrayList<String>();
        StringBuilder arg = new StringBuilder();
        boolean inQuotes = false;
        boolean inArg = false;
        int i = 0;

        while(i < line.length())
        {
            char c = line.charAt(i);

            if(c == '\\')
            {
                int backslashes = 0;

                while(i < line.length() && line.charAt(i) == '\\')
                {
                    backslashes++;
                    i++;
                }

                inArg = true;

                if(i < line.length() && line.charAt(i) == '"')
                {
                    arg.append("\\".repeat(backslashes/2));

                    if(backslashes%2 == 1)
                    {
                        arg.append('"');
                        i++;
                    }
                }
                else
                    arg.append("\\".repeat(backslashes));
            }
            else if(c == '"')
            {
                inQuotes = !inQuotes;
                inArg = true;
                i++;
            }
            else if((c == ' ' || c == '\t') && !inQuotes)
            {
                if(inArg)
                {
                    args.add(arg.toString());
                    arg.setLength(0);
                    inArg = false;
                }
                i++;
            }
            else
            {
                arg.append(c);
                inArg = true;
                i++;
            }
        }

        if(inArg)
            args.add(arg.toString());

        return args;
    }

    /* What the ssh client of a Windows machine gets: ProcessBuilder wraps in quotes an argument with spaces. */
    private static String roundTrip(String command)
    {
        List<String> args = splitCommandLine("\"" + RemoteQuoting.escapeQuotes(command) + "\"");

        assertEquals(1, args.size(), "one argument expected for: " + command);

        return args.get(0);
    }

    @Test
    void modelSplitsLikeTheMicrosoftRuntime()
    {
        assertEquals(List.of("a b", "c"), splitCommandLine("\"a b\" c"));
        assertEquals(List.of("a\"b"), splitCommandLine("a\\\"b"));
        assertEquals(List.of("a\\b"), splitCommandLine("a\\b"));
        assertEquals(List.of("a\\"), splitCommandLine("\"a\\\\\""));
        assertEquals(List.of("a\\\" b"), splitCommandLine("\"a\\\\\\\" b\""));
    }

    @Test
    void commandWithoutQuotesOrBackslashesIsUnchanged()
    {
        assertEquals("cmd /c cd C:&&dir", RemoteQuoting.escapeQuotes("cmd /c cd C:&&dir"));
    }

    @Test
    void backslashesNotBeforeAQuoteAreUnchanged()
    {
        assertEquals("cd C:\\Program Files\\FastMPJ&&dir", RemoteQuoting.escapeQuotes("cd C:\\Program Files\\FastMPJ&&dir"));
    }

    @Test
    void quoteBecomesBackslashQuote()
    {
        assertEquals("cmd /c \\\"cd x\\\"", RemoteQuoting.escapeQuotes("cmd /c \"cd x\""));
    }

    @Test
    void backslashesRightBeforeAQuoteAreDoubledAndTheQuoteEscaped()
    {
        assertEquals("a\\\\\\\"b", RemoteQuoting.escapeQuotes("a\\\"b"));
        assertEquals("a\\\\\\\\\\\"b", RemoteQuoting.escapeQuotes("a\\\\\"b"));
    }

    @Test
    void trailingBackslashesAreDoubledBecauseTheArgumentIsWrappedInQuotes()
    {
        assertEquals("a\\\\", RemoteQuoting.escapeQuotes("a\\"));
        assertEquals("a\\\\\\\\", RemoteQuoting.escapeQuotes("a\\\\"));
    }

    @Test
    void emptyCommand()
    {
        assertEquals("", RemoteQuoting.escapeQuotes(""));
    }

    @Test
    void theRemoteCommandOfTheLauncherArrivesIntact()
    {
        String command = "cmd /c \"cd C:\\Users\\me\\FastMPJ&&set FMPJ_HOME=C:\\Program Files\\FastMPJ&&\"C:\\Program Files\\Java\\bin\\java.exe\" -p 11030\"";

        assertEquals(command, roundTrip(command));
    }

    @Test
    void anyTextArrivesIntact()
    {
        String alphabet = "ab &\\\"";
        Random random = new Random(42);

        for(int n = 0; n < 5000; n++)
        {
            StringBuilder text = new StringBuilder();
            int length = random.nextInt(14);

            for(int i = 0; i < length; i++)
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));

            String command = text.toString();

            assertEquals(command, roundTrip(command), "text: [" + command + "]");
        }
    }

    private static String shellEcho(String word) throws IOException, InterruptedException
    {
        Process process = new ProcessBuilder("sh", "-c", "printf %s " + word).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertEquals(0, process.waitFor());

        return output;
    }

    @Test
    void shellQuoteSurvivesARealShell() throws Exception
    {
        assumeTrue(new File("/bin/sh").canExecute());

        String[] values = { "", "plain", "with space", "it's", "'", "''", "a'b'c", "$HOME", "`id`", "$(id)", "a\"b", "a\\b", "a;b&&c|d", "*", "line1\nline2", "-n" };

        for(String value : values)
            assertEquals(value, shellEcho(RemoteQuoting.shellQuote(value)), "value: [" + value + "]");
    }

    @Test
    void shellQuoteWrapsInSingleQuotes()
    {
        assertEquals("'abc'", RemoteQuoting.shellQuote("abc"));
        assertEquals("''", RemoteQuoting.shellQuote(""));
        assertEquals("'it'\\''s'", RemoteQuoting.shellQuote("it's"));
    }

    private static final String[] TRICKY = { "", "plain", "with space", "it's", "'", "a'b'c", "$HOME", "`id`", "$(id)", "a\"b", "a\\b", "a;b&&c|d", "*", "line1\nline2", "-n", "~", "a=b", "x y'z" };

    @Test
    void shellWordSurvivesARealShell() throws Exception
    {
        assumeTrue(new File("/bin/sh").canExecute());

        for(String value : TRICKY)
            assertEquals(value, shellEcho(RemoteQuoting.shellWord(value)), "value: [" + value + "]");
    }

    @Test
    void shellWordLeavesAloneWhatTheShellDoesNotTouch()
    {
        assertEquals("/opt/fmpj/lib", RemoteQuoting.shellWord("/opt/fmpj/lib"));
        assertEquals("/a/b.jar:/c/d.jar", RemoteQuoting.shellWord("/a/b.jar:/c/d.jar"));
        assertEquals("n1_x-2,+%@", RemoteQuoting.shellWord("n1_x-2,+%@"));
        assertEquals(":0", RemoteQuoting.shellWord(":0"));
        assertEquals("/Opt/FMPJ/Lib_2", RemoteQuoting.shellWord("/Opt/FMPJ/Lib_2"));
        assertEquals("'a=b/java'", RemoteQuoting.shellWord("a=b/java"));
    }

    @Test
    void shellWordQuotesWhatTheShellWouldChange()
    {
        assertEquals("''", RemoteQuoting.shellWord(""));
        assertEquals("'/my dir/lib'", RemoteQuoting.shellWord("/my dir/lib"));
        assertEquals("'a;b'", RemoteQuoting.shellWord("a;b"));
        assertEquals("'it'\\''s'", RemoteQuoting.shellWord("it's"));
        assertEquals("'$HOME'", RemoteQuoting.shellWord("$HOME"));
        assertEquals("'~'", RemoteQuoting.shellWord("~"));
    }
}
