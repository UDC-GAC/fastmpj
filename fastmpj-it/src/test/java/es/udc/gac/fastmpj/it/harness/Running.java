package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

/**
 * A command that has been started. Its output goes to a file, so the test can look at it while the
 * command is still running, and nothing blocks if the test does not read it.
 */
public final class Running
{
    private final Process process;
    private final Path outputFile;
    private final Instant started = Instant.now();

    Running(Process process, Path outputFile)
    {
        this.process = process;
        this.outputFile = outputFile;
    }

    public String output()
    {
        try
        {
            return Files.readString(outputFile);
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    public boolean isAlive()
    {
        return process.isAlive();
    }

    public long pid()
    {
        return process.pid();
    }

    /** Waits until the output contains the text; false if it does not show up in time. */
    public boolean awaitOutput(String text, Duration timeout)
    {
        return Wait.until(timeout, () -> output().contains(text));
    }

    /** Waits for the command to end. If it does not, it is killed together with everything it started. */
    public Result await(Duration timeout)
    {
        boolean finished;

        try
        {
            finished = process.waitFor(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
            finished = false;
        }

        if(!finished)
            kill();

        return new Result(finished ? process.exitValue() : -1, output(), !finished, Duration.between(started, Instant.now()));
    }

    /** Kills the command and the processes it started. */
    public void kill()
    {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }
}
