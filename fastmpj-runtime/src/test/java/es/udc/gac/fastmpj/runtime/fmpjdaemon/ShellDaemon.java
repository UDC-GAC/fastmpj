package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A real daemon server for the tests of what talks to it, with ranks that are shell scripts: the script is the class of the job
 * and the rank is its first argument. It listens on a loopback address and its times are in milliseconds.
 */
public final class ShellDaemon implements AutoCloseable
{
    public static final byte[] SECRET = new byte[es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.Protocol.SECRET_LENGTH];

    static
    {
        SECRET[0] = 7;
    }

    private final DaemonServer server;
    private final Thread serving;
    private final List<Process> processes = new CopyOnWriteArrayList<>();

    public ShellDaemon(String bind, int port, int heartbeatMillis)
    {
        ServerOptions options = new ServerOptions().bind(bind).port(port).timeoutMillis(1000).heartbeatMillis(heartbeatMillis).productVersion("test");
        server = new DaemonServer(options, SECRET, job ->
        {
            List<Process> started = new ArrayList<>();

            for(int rank : job.ranks())
            {
                Process process = new ProcessBuilder("sh", "-c", job.spec().className(), "sh", String.valueOf(rank)).redirectErrorStream(true).start();
                processes.add(process);
                started.add(process);
            }

            return started;
        });
        server.listen();
        serving = new Thread(server::serve, "test-shell-daemon");
        serving.setDaemon(true);
        serving.start();
    }

    public ShellDaemon(int heartbeatMillis)
    {
        this("127.0.0.1", 0, heartbeatMillis);
    }

    public int port()
    {
        return server.port();
    }

    /** Every process that the daemon has started. */
    public List<Process> processes()
    {
        return processes;
    }

    public boolean allDead()
    {
        return !processes.isEmpty() && processes.stream().noneMatch(Process::isAlive);
    }

    @Override
    public void close()
    {
        server.stop();

        try
        {
            serving.join(10_000);
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }

        processes.forEach(Process::destroyForcibly);
    }

    public static boolean until(int millis, java.util.function.BooleanSupplier condition)
    {
        long deadline = System.nanoTime() + millis * 1_000_000L;

        while(!condition.getAsBoolean())
        {
            if(System.nanoTime() > deadline)
                return false;

            try
            {
                Thread.sleep(10);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        return true;
    }
}
