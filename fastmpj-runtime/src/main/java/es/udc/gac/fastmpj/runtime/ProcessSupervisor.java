package es.udc.gac.fastmpj.runtime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Supervises the processes that one machine runs for a job: relays their output and decides when the job is over, which is
 * when all have ended or when one ends with an error. The others are then killed and the job is aborted.
 */
public final class ProcessSupervisor
{
    private static final System.Logger LOG = FMPJLogging.getLogger(ProcessSupervisor.class);
    private static final long SLEEP_TIME = 10; // In milliseconds;
    private static final int MAX_LINE_LENGTH = 16384; // In characters;
    private static final int DESTROY_TIMEOUT = 5; // In seconds;

    private ProcessSupervisor()
    {}

    /** A process of the job and the ranks that run in it: one for the processes of a cluster, all of them (as threads) for smdev. */
    public static final class Watched
    {
        final Process process;
        private final int firstRank;
        private final int lastRank;

        public Watched(Process process, int firstRank, int lastRank)
        {
            this.process = process;
            this.firstRank = firstRank;
            this.lastRank = lastRank;
        }

        public int firstRank()
        {
            return firstRank;
        }

        public int lastRank()
        {
            return lastRank;
        }

        /**
         * @param ranks     the ranks that this machine runs
         * @param processes what the starter launched for them
         */
        public static List<Watched> of(JobSpec spec, int[] ranks, List<Process> processes)
        {
            List<Watched> watched = new ArrayList<>();

            if(spec.starter() == es.udc.gac.fastmpj.runtime.starter.FMPJStarter.MULTICORE)
                watched.add(new Watched(processes.get(0), ranks[0], ranks[ranks.length - 1]));
            else
            {
                for(int i = 0; i < processes.size(); i++)
                    watched.add(new Watched(processes.get(i), ranks[i], ranks[i]));
            }

            return watched;
        }
    }

    /** A process that ended on its own, with the code it ended with: that of a signal is 128 plus its number. */
    public static final class Exit
    {
        private final int firstRank;
        private final int lastRank;
        private final int code;
        private final long endedNanos;
        private final int index;

        public Exit(int firstRank, int lastRank, int code)
        {
            this(firstRank, lastRank, code, -1);
        }

        private Exit(int firstRank, int lastRank, int code, int index)
        {
            this.firstRank = firstRank;
            this.lastRank = lastRank;
            this.code = code;
            this.endedNanos = System.nanoTime();
            this.index = index;
        }

        /** The {@code System.nanoTime()} at which the process was found to have ended. */
        public long endedNanos()
        {
            return endedNanos;
        }

        public int firstRank()
        {
            return firstRank;
        }

        public int lastRank()
        {
            return lastRank;
        }

        public int code()
        {
            return code;
        }
    }

    /** Where the output of the processes goes; an {@code IOException} means that nobody receives it any more. */
    public interface Output
    {
        void line(String line, int rank) throws IOException;

        /**
         * A process has ended on its own. It is called as soon as it is known, in the order in which the processes ended and after
         * all the output of that process, and while the others still run: whoever is waiting for the end of a rank hears it at once.
         */
        default void exited(Exit exit) throws IOException
        {}

        /** Nothing more is waiting to be relayed at this moment, and again at the end: the time to send what has been gathered. */
        default void idle() throws IOException
        {}
    }

    public static final class Result
    {
        private final List<Exit> exits;
        private final Exit failure;
        private final List<Exit> killedExits;
        private final boolean stopped;

        Result(List<Exit> exits, Exit failure, List<Exit> killedExits, boolean stopped)
        {
            this.exits = List.copyOf(exits);
            this.failure = failure;
            this.killedExits = List.copyOf(killedExits);
            this.stopped = stopped;
        }

        /** The processes that ended on their own, in the order they ended; those that the supervisor killed are not here. */
        public List<Exit> exits()
        {
            return exits;
        }

        /** The first process that ended with an error, null if there was none. */
        public Exit failure()
        {
            return failure;
        }

        /** The processes that were still running and had to be killed. */
        public int killed()
        {
            return killedExits.size();
        }

        /** The processes that the supervisor killed, with the code they ended with. */
        public List<Exit> killedExits()
        {
            return killedExits;
        }

        /** True if the job was stopped from outside (the thread was interrupted or the output could not be delivered) and not because a rank failed. */
        public boolean stopped()
        {
            return stopped;
        }
    }

    /**
     * Relays the output and waits until all the processes have ended, one fails, the thread is interrupted (which is how a
     * daemon kills a job) or the output cannot be delivered; in the last three cases the processes that run are killed.
     */
    public static Result supervise(List<Watched> watched, Output output)
    {
        int n = watched.size();
        OutputReader[] readers = new OutputReader[n];
        Queue<Exit> ended = new ConcurrentLinkedQueue<>();
        List<Exit> processed = new ArrayList<>();
        boolean stop = false;

        for(int i = 0; i < n; i++)
        {
            Watched w = watched.get(i);
            final int index = i;
            readers[i] = new OutputReader(w.process.getInputStream());
            // The order in which the processes end is the order of this queue, and not that in which they would be looked at
            w.process.onExit().thenAccept(p -> ended.add(new Exit(w.firstRank, w.lastRank, p.exitValue(), index)));
        }

        LOG.log(Level.DEBUG, () -> "Supervising the processes of the job: processes=" + n);

        try
        {
            while(true)
            {
                boolean relayed = false;

                for(int i = 0; i < n; i++)
                {
                    String line = readers[i].readLine();

                    if(line != null)
                    {
                        output.line(line, watched.get(i).firstRank);
                        relayed = true;
                    }
                }

                // A process that has ended is reported after the last of its output, and without waiting for the others
                Exit exit;

                while((exit = ended.poll()) != null)
                {
                    processed.add(exit);
                    drain(readers[exit.index], watched.get(exit.index).firstRank, output);
                    output.exited(exit);
                }

                if(processed.size() == n || firstFailure(processed) != null)
                {
                    drain(readers, watched, output);
                    output.idle();
                    break;
                }

                if(Thread.interrupted())
                {
                    LOG.log(Level.INFO, "Job killed, or the daemon is shutting down: the processes are destroyed");
                    stop = true;
                    break;
                }

                if(!relayed)
                {
                    output.idle();
                    Thread.sleep(SLEEP_TIME);
                }
            }
        }
        catch(InterruptedException e)
        {
            LOG.log(Level.INFO, "Job killed, or the daemon is shutting down: the processes are destroyed");
            stop = true;
        }
        catch(IOException e)
        {
            LOG.log(Level.ERROR, "The output of the processes cannot be delivered (the client may have gone away): the processes are destroyed", e);
            stop = true;
        }

        // What ended before this point is the job; what ends because it is killed is not
        Exit late;

        while((late = ended.poll()) != null)
            processed.add(late);

        List<Exit> exits = new ArrayList<>(processed);
        Exit failure = firstFailure(exits);
        List<Watched> running = new ArrayList<>();

        for(Watched w : watched)
        {
            if(w.process.isAlive())
                running.add(w);
        }

        List<Exit> killedExits = new ArrayList<>();

        if(!running.isEmpty() && (failure != null || stop))
        {
            destroy(running.stream().map(w -> w.process).collect(Collectors.toList()));

            for(Watched w : running)
                killedExits.add(new Exit(w.firstRank, w.lastRank, w.process.isAlive() ? 1 : w.process.exitValue()));
        }

        final int killed = killedExits.size();
        LOG.log(failure != null ? Level.WARNING : Level.DEBUG, () -> "Supervision finished: exits=" + exits.size() + ", failure="
                + (failure == null ? "none" : "ranks " + failure.firstRank + "-" + failure.lastRank + " code " + failure.code) + ", killed=" + killed);

        return new Result(exits, failure, killedExits, stop);
    }

    /** The text of the line that tells why the job is aborted; {@code remaining} is how many processes it still has to kill. */
    public static String abortMessage(Exit failure, String host, int remaining)
    {
        String who = failure.firstRank == failure.lastRank ? "rank " + failure.firstRank : "ranks " + failure.firstRank + "-" + failure.lastRank;

        return "Job aborted: " + who + " on host " + host + " exited with code " + failure.code
                + (remaining > 0 ? "; terminating the remaining " + remaining + " processes" : "");
    }

    private static Exit firstFailure(Iterable<Exit> exits)
    {
        for(Exit exit : exits)
        {
            if(exit.code != 0)
                return exit;
        }

        return null;
    }

    /** What a process printed before it ended is still in the pipe. */
    private static void drain(OutputReader[] readers, List<Watched> watched, Output output) throws IOException
    {
        for(int i = 0; i < readers.length; i++)
            drain(readers[i], watched.get(i).firstRank, output);
    }

    private static void drain(OutputReader reader, int rank, Output output) throws IOException
    {
        String line;

        while((line = reader.readLine()) != null)
            output.line(line, rank);

        if((line = reader.readPending()) != null)
            output.line(line, rank);
    }

    private static void destroy(List<Process> processes)
    {
        for(Process process : processes)
            process.destroy();

        try
        {
            for(Process process : processes)
            {
                /* A process that ignores the termination signal is killed */
                if(!process.waitFor(DESTROY_TIMEOUT, TimeUnit.SECONDS))
                {
                    process.destroyForcibly();
                    process.waitFor();
                }
            }
        }
        catch(InterruptedException e)
        {
            for(Process process : processes)
                process.destroyForcibly();

            Thread.currentThread().interrupt();
        }
    }

    /* Reads the output of a process without ever blocking: a rank that has printed only part of a line must not
     * stall the others, nor prevent this thread from being interrupted. A line longer than MAX_LINE_LENGTH is
     * split, so that it fits in the 64 KB that DataOutputStream.writeUTF accepts and a rank cannot make the
     * memory grow without limit.
     */
    private static final class OutputReader
    {
        private final BufferedReader reader;
        private final StringBuilder line = new StringBuilder();
        private boolean skipLineFeed = false;

        OutputReader(InputStream in)
        {
            this.reader = new BufferedReader(new InputStreamReader(in));
        }

        /* Returns the next complete line, or null if there is none yet */
        String readLine() throws IOException
        {
            while(reader.ready())
            {
                int c = reader.read();

                if(c == -1)
                    break;

                if(c == '\n' && skipLineFeed)
                {
                    skipLineFeed = false;
                    continue;
                }

                skipLineFeed = false;

                if(c == '\n' || c == '\r')
                {
                    skipLineFeed = (c == '\r');
                    return takeLine();
                }

                line.append((char) c);

                if(line.length() >= MAX_LINE_LENGTH)
                    return takeLine();
            }

            return null;
        }

        /* Returns the text of a last line that has no line terminator, or null */
        String readPending()
        {
            return (line.length() > 0) ? takeLine() : null;
        }

        private String takeLine()
        {
            String result = line.toString();
            line.setLength(0);
            return result;
        }
    }
}
