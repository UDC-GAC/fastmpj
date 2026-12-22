package es.udc.gac.fastmpj.runtime.launcher;

import java.util.regex.Pattern;

/* Quoting of the command lines that SSHLauncher sends to the remote machine. It is kept apart from the
 * launcher because that class needs a configured FMPJ_HOME as soon as it is loaded.
 */
final class RemoteQuoting
{
    private static final Pattern SAFE_WORD = Pattern.compile("[A-Za-z0-9_@%+:,./-]+");

    private RemoteQuoting()
    {
    }

    /* A word for the shell of a Unix machine: what it would not change is left as it is, so that the command is the
     * same as an unquoted one when the paths are plain. The "=" is not in the set because a word like a=b/java is an
     * assignment for the shell when it is the command. */
    static String shellWord(String value)
    {
        if(SAFE_WORD.matcher(value).matches())
            return value;

        return shellQuote(value);
    }

    static String shellQuote(String value)
    {
        return "'"+value.replace("'","'\\''")+"'";
    }

    /* ProcessBuilder only wraps an argument with spaces in quotes, and the ssh client (a Windows program)
     * removes the quotes it finds inside while splitting its own command line. Without the escapes the
     * remote shell would receive the command without the quotes that keep "&&" away from it, so the
     * quotes must be escaped following the rules of the Microsoft C runtime: a quote becomes \" and the
     * backslashes right before it are doubled.
     */
    static String escapeQuotes(String command)
    {
        StringBuilder escaped = new StringBuilder();
        int backslashes = 0;

        for(char c : command.toCharArray())
        {
            if(c == '\\')
                backslashes++;
            else
            {
                if(c == '"')
                    escaped.append("\\".repeat(2*backslashes+1));
                else
                    escaped.append("\\".repeat(backslashes));

                backslashes = 0;
                escaped.append(c);
            }
        }

        escaped.append("\\".repeat(2*backslashes));

        return escaped.toString();
    }
}
