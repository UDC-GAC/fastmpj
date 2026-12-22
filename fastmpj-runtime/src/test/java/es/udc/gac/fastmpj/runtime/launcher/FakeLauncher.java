package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import es.udc.gac.fastmpj.runtime.FMPJConfig;

/**
 * A bootstrap method for the tests of the boot: it "starts" the daemon of a machine by calling what the test gives, after the delay
 * that the test says (a JVM takes a while to start), and the machines that have no delay never start. It is in this package because
 * the constructor of Launcher is not visible elsewhere.
 */
public final class FakeLauncher extends Launcher
{
    /** Starts the daemon of a machine. */
    public interface Daemons
    {
        void start(String host) throws IOException;
    }

    private final Daemons daemons;
    private final Map<String, Long> delays;
    private final Map<String, String> failures;
    private final boolean startsDaemons;
    private volatile String[] machines = new String[0];

    /** The machines that remoteSpawn was asked to start, in order. */
    public final List<String> spawned = new CopyOnWriteArrayList<>();
    public final AtomicInteger finalized = new AtomicInteger();
    public final AtomicInteger failedCalls = new AtomicInteger();

    /**
     * @param delays   machine to milliseconds until its daemon is up; a machine that is not there never starts
     * @param failures machine to the error that the launcher reports when it is asked whether that daemon failed
     */
    public FakeLauncher(FMPJConfig config, Daemons daemons, Map<String, Long> delays, Map<String, String> failures, boolean startsDaemons)
    {
        super(config, Map.of());
        this.daemons = daemons;
        this.delays = delays;
        this.failures = failures;
        this.startsDaemons = startsDaemons;
    }

    @Override
    public Nodes discover(String machineFile, int defaultSlots)
    {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean startsDaemons()
    {
        return startsDaemons;
    }

    @Override
    public void remoteSpawn(String[] toStart, int port, String[] error)
    {
        machines = toStart.clone();

        for(String machine : toStart)
        {
            if(machine == null)
                continue;

            spawned.add(machine);
            Long delay = delays.get(machine);

            if(delay != null)
            {
                Thread thread = new Thread(() ->
                {
                    try
                    {
                        Thread.sleep(delay);
                        daemons.start(machine);
                    }
                    catch(IOException | InterruptedException e)
                    {
                        throw new IllegalStateException(e);
                    }
                }, "fake-launch-" + machine);
                thread.setDaemon(true);
                thread.start();
            }
        }
    }

    @Override
    public boolean failed(int daemon, String[] error)
    {
        failedCalls.incrementAndGet();
        String reason = failures.get(machines[daemon]);

        if(reason == null)
            return false;

        error[daemon] = reason;

        return true;
    }

    @Override
    public String timeoutHint()
    {
        return "the hint of the fake launcher";
    }

    @Override
    public void finalizeSpawn()
    {
        finalized.incrementAndGet();
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        return null;
    }

    @Override
    public boolean isAvailable()
    {
        return true;
    }

    @Override
    public String toString()
    {
        return "Fake";
    }
}
