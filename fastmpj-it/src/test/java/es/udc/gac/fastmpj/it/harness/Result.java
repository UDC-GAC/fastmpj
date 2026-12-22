package es.udc.gac.fastmpj.it.harness;

import java.time.Duration;

/**
 * What a command printed (standard output and error together) and how it ended.
 *
 * @param exitCode  exit status, or -1 if it was killed for taking longer than allowed
 * @param output    everything the command printed
 * @param timedOut  true if the command was still running at the deadline and had to be killed
 * @param elapsed   time the command took
 */
public final class Result
{
    private final int exitCode;
    private final String output;
    private final boolean timedOut;
    private final Duration elapsed;

    public Result(int exitCode, String output, boolean timedOut, Duration elapsed)
    {
        this.exitCode = exitCode;
        this.output = output;
        this.timedOut = timedOut;
        this.elapsed = elapsed;
    }

    public int exitCode()
    {
        return exitCode;
    }

    public String output()
    {
        return output;
    }

    public boolean timedOut()
    {
        return timedOut;
    }

    public Duration elapsed()
    {
        return elapsed;
    }

    public boolean contains(String text)
    {
        return output.contains(text);
    }

    /** Number of lines that contain the text. */
    public long count(String text)
    {
        return output.lines().filter(line -> line.contains(text)).count();
    }

    @Override
    public String toString()
    {
        return "exit=" + exitCode + (timedOut ? " (TIMED OUT)" : "") + " in " + elapsed.toMillis() + " ms\n" + output;
    }
}
