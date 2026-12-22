package es.udc.gac.fastmpj.runtime.launcher;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.System.Logger.Level;

import es.udc.gac.fastmpj.runtime.FMPJLogging;

/* What the launchers that run a command for the daemons (ssh, srun, qrsh, cscript) report when the command ends. The text
 * that the command printed is the reason of the failure, and the pipe can be read only once, so an instance that is
 * asked for several daemons (a single srun starts all of them) keeps what it read.
 */
final class ProcessExit
{
    private static final System.Logger LOG = FMPJLogging.getLogger(ProcessExit.class);

    private String output = null;

    /* false while the command is running. When it has ended, error[daemon] gets what it printed. It has failed
     * if it ended with a non-zero code or, if anyExitFails, with any code. */
    boolean failed(Process process, boolean anyExitFails, int daemon, String[] error)
    {
        try
        {
            final int value = process.exitValue();

            if(output == null)
            {
                output = readOutput(process);

                LOG.log(Level.DEBUG, () -> "Launch command ended: daemon=" + daemon + ", exitCode=" + value + ", output=" + output);
            }

            // failed() is asked again while the daemon is waited for, and the pipe has been read by then: the reason that was found is kept
            if(output.isEmpty())
            {
                if(error[daemon] == null || error[daemon].isEmpty())
                    error[daemon] = "Unknown error";
            }
            else
                error[daemon] = output;

            return anyExitFails || value != 0;
        }
        catch(IllegalThreadStateException e)
        {
            return false;
        }
        catch(IOException e)
        {
            error[daemon] = e.getMessage();
            return true;
        }
    }

    /* Every line is kept: the last one used to be lost, and it is the one with the reason. */
    private static String readOutput(Process process) throws IOException
    {
        StringBuilder output = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
        String line;

        while((line = reader.readLine()) != null)
        {
            if(!line.isEmpty())
            {
                if(output.length() != 0)
                    output.append(' ');

                output.append(line);
            }
        }

        return output.toString();
    }
}
