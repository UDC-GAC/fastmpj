package es.udc.gac.fastmpj.runtime;


import java.lang.System.Logger.Level;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.launcher.Launcher;
import es.udc.gac.fastmpj.runtime.launcher.Launchers;

final class FMPJBoot
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJBoot.class);
    static final CommandSpec SPEC = CommandSpec.of("fmpjdboot", "Daemons on several machines", "Start the FastMPJ daemons of the nodes listed in a hostfile", "[OPTIONS]")
            .option(CommonOptions.hostfile("Options"))
            .option(CommonOptions.number("Options", "Number of daemons to start (default: all the nodes)"))
            .option(CommonOptions.port("Options"));
    /** How long a daemon is waited for before the launcher is asked whether it has failed, and how many such windows it is waited for. */
    private static final long WINDOW_MILLIS = 3000;
    private static final int MAX_NUM_RETRIES = 3;
    /** The pause between two rounds of questions to the daemons that have not answered yet starts short, because a daemon that is coming up is soon there, and doubles up to the last. */
    private static final long FIRST_PAUSE_MILLIS = 10;
    private static final long LAST_PAUSE_MILLIS = 250;

    /** What starting the daemons of a list of machines came to. */
    static final class Result
    {
        private final int running;
        private final List<String> started;
        private final String output;

        Result(int running, List<String> started, String output)
        {
            this.running = running;
            this.started = List.copyOf(started);
            this.output = output;
        }

        /** The daemons that are running, those that were already and those that were started. */
        int running()
        {
            return running;
        }

        /** The machines where a daemon was started, in the order of the list: only those are for the caller to stop. */
        List<String> started()
        {
            return started;
        }

        /** What was said of each machine, whether it was printed or not. */
        String output()
        {
            return output;
        }
    }


    /** What is said of a daemon that did not answer in time: the error that the launcher knows, else its hint of where the cause is, else that it is unknown. */
    static String timeoutMessage(String error, String hint)
    {
        if(error != null && !error.equals(""))
            return "is not possible! (Timeout Exceeded. Error: "+error+")\n";

        return "is not possible! (Timeout Exceeded. "+(hint != null ? hint : "Unknown error")+")\n";
    }

    /** The answer of a machine to the question whether its daemon runs. */
    private static final class Answer
    {
        final Probe probe;
        final boolean unknownHost;

        Answer(Probe probe, boolean unknownHost)
        {
            this.probe = probe;
            this.unknownHost = unknownHost;
        }
    }

    private static Answer ask(DaemonConnector connector, String machine, int port)
    {
        try
        {
            return new Answer(connector.probe(machine, port), false);
        }
        catch(UnknownHostException e)
        {
            return new Answer(null, true);
        }
    }

    /** What is said of each machine, a line each, in the order of the list and as soon as the lines before it are said. */
    private static final class Output
    {
        private final List<String> nodes;
        private final int port;
        private final boolean detailed;
        private final StringBuilder text = new StringBuilder();
        private int said = 0;

        Output(List<String> nodes, int port, boolean detailed)
        {
            this.nodes = nodes;
            this.port = port;
            this.detailed = detailed;
        }

        void flush(String[] messages)
        {
            while(said < messages.length && messages[said] != null)
            {
                String line = nodes.get(said)+": Starting fmpjd in port "+port+"..."+messages[said];
                text.append(line);

                if(detailed)
                    System.out.print(line);

                said++;
            }
        }

        String text()
        {
            return text.toString();
        }
    }

    /**
     * Starts the daemon of every machine where there is none, and says what happened to each, in the order of the list.
     *
     * <p>It asks the machines at the same time ({@code maxParallel} at a time), asks the launcher to start the daemons that are missing,
     * and then asks those machines again, in rounds, until each has answered, has been refused, or has been given up: after a window the
     * launcher is asked whether its daemon failed, and after {@code MAX_NUM_RETRIES} windows it is given up. The rounds are separated by
     * pauses that grow, so that a machine that is starting is not asked in a loop. The launcher is asked from the thread of the caller only.
     *
     * @param windowMillis how long a window is
     */
    static Result launchDaemons(Launcher launcher, List<String> machines, int port, int ndaemons, DaemonConnector connector, int maxParallel, boolean detailed,
            long windowMillis)
    {
        List<String> nodes = machines.subList(0, ndaemons);
        List<Integer> all = IntStream.range(0, ndaemons).boxed().collect(Collectors.toList());
        String[] machinesLaunch = new String[ndaemons];
        String[] error = new String[ndaemons];
        String[] messages = new String[ndaemons];
        boolean[] waiting = new boolean[ndaemons];
        boolean[] started = new boolean[ndaemons];
        int[] running = {0};
        int[] toLaunch = {0};
        Output output = new Output(nodes, port, detailed);

        /* Check which daemons are already running, all the machines at the same time */
        NodeTasks.forEachOrdered(all, maxParallel, i -> ask(connector, nodes.get(i), port), (i, answer) ->
        {
            if(answer.unknownHost)
                error[i] = "Host "+nodes.get(i)+ " is unknown";
            else if(answer.probe.status() == Probe.Status.REFUSED)
                /* There is a daemon that this user cannot use: starting another one is not possible either */
                error[i] = answer.probe.detail();
            else if(answer.probe.status() == Probe.Status.NOT_RUNNING)
            {
                /* If the daemon is not running -> select this machine */
                machinesLaunch[i] = nodes.get(i);
                toLaunch[0]++;
            }
        });

        LOG.log(Level.DEBUG, () -> "Checked the daemons: machines=" + ndaemons + ", to launch=" + toLaunch[0] + ", port=" + port);

        if(toLaunch[0] > 0 && !launcher.startsDaemons())
        {
            List<String> missing = new ArrayList<>();

            for(String m : machinesLaunch)
                if(m != null)
                    missing.add(m);

            throw new FMPJRuntimeException("No FastMPJ daemon is listening on port " + port + " of " + String.join(", ", missing)
                    + ". With fmpjBootstrap=manual the daemons are not started by FastMPJ: start fmpjd on every node beforehand.");
        }

        /* Launch the daemons needed (machinesLaunch[i] != null) */
        launcher.remoteSpawn(machinesLaunch, port, error);

        long[] windowStart = new long[ndaemons];
        int[] retries = new int[ndaemons];
        long spawned = System.nanoTime();

        for(int i=0;i<ndaemons;i++)
        {
            final String host = nodes.get(i);
            windowStart[i] = spawned;

            if(machinesLaunch[i] != null && error[i] == null)
                waiting[i] = true;
            else if(error[i] == null)
            {
                messages[i] = "already running\n";
                running[0]++;
                LOG.log(Level.INFO, () -> "Daemon already running: host=" + host + ", port=" + port);
            }
            else
            {
                messages[i] = "is not possible! ("+error[i]+")\n";
                final String reason = error[i];
                LOG.log(Level.WARNING, () -> "Daemon cannot be launched: host=" + host + ", port=" + port + ", reason=" + reason);
            }
        }

        output.flush(messages);

        List<Integer> pending = pending(waiting);

        /* Wait for the daemons that were launched, asking all of them in each round */
        while(!pending.isEmpty())
        {
            NodeTasks.forEachOrdered(pending, maxParallel, i -> ask(connector, nodes.get(i), port), (i, answer) ->
            {
                final String host = nodes.get(i);

                if(answer.unknownHost)
                    throw new FMPJRuntimeException(new UnknownHostException(host));

                Probe probe = answer.probe;

                if(probe.status() == Probe.Status.RUNNING)
                {
                    messages[i] = "started\n";
                    running[0]++;
                    started[i] = true;
                    waiting[i] = false;
                    LOG.log(Level.INFO, () -> "Daemon started: host=" + host + ", port=" + port);
                }
                else if(probe.status() == Probe.Status.REFUSED)
                {
                    /* It is running, but it does not accept this user: waiting will not change that */
                    error[i] = probe.detail();
                    messages[i] = "is not possible! ("+probe.detail()+")\n";
                    waiting[i] = false;
                    final String reason = probe.detail();
                    LOG.log(Level.WARNING, () -> "Daemon started but it refuses this client: host=" + host + ", port=" + port + ", reason=" + reason);
                }
                else if((System.nanoTime() - windowStart[i]) / 1_000_000 >= windowMillis)
                {
                    if(launcher.failed(i, error))
                    {
                        /* Daemon has failed */
                        messages[i] = "is not possible! (Error: "+error[i]+")\n";
                        waiting[i] = false;
                        final String reason = error[i];
                        LOG.log(Level.WARNING, () -> "Daemon failed to start: host=" + host + ", port=" + port + ", reason=" + reason);
                    }
                    else if(++retries[i] == MAX_NUM_RETRIES)
                    {
                        messages[i] = timeoutMessage(error[i], launcher.timeoutHint());
                        waiting[i] = false;
                        final String reason = error[i];
                        final long waited = windowMillis * MAX_NUM_RETRIES;
                        LOG.log(Level.WARNING, () -> "Daemon did not answer in time: host=" + host + ", port=" + port + ", waited=" + waited
                                + " ms, reason=" + (reason != null && !reason.equals("") ? reason : "unknown"));
                    }
                    else
                        windowStart[i] = System.nanoTime();
                }
            });

            output.flush(messages);
            pending = pending(waiting);

            if(!pending.isEmpty())
            {
                try
                {
                    Thread.sleep(pauseMillis((System.nanoTime() - spawned) / 1_000_000));
                }
                catch(InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                    throw new FMPJRuntimeException(e);
                }
            }
        }

        launcher.finalizeSpawn();

        List<String> startedHosts = new ArrayList<>();

        for(int i=0;i<ndaemons;i++)
            if(started[i])
                startedHosts.add(nodes.get(i));

        return new Result(running[0], startedHosts, output.text());
    }

    /** The pause after a round: a fifth of the time since the daemons were ordered, so that one that is up is noticed soon and a long wait does not ask in a loop. */
    static long pauseMillis(long elapsedMillis)
    {
        return Math.min(Math.max(elapsedMillis / 5, FIRST_PAUSE_MILLIS), LAST_PAUSE_MILLIS);
    }

    private static List<Integer> pending(boolean[] waiting)
    {
        List<Integer> pending = new ArrayList<>();

        for(int i=0;i<waiting.length;i++)
            if(waiting[i])
                pending.add(i);

        return pending;
    }

    static Result bootDaemons(Launcher launcher, List<String> machines, int port, int numToStart, boolean detailed) throws FMPJRuntimeException
    {
        FMPJConfig config = FMPJConfig.get();

        if(port == DaemonServer.NO_PORT)
            port = config.daemonPort();

        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("# FastMPJ Runtime: Operating System detected is <"+FMPJRuntimeUtil.OS_NAME+">");
        System.out.println("# FastMPJ Runtime: Bootstrap Method selected is <"+launcher.toString()+"> ");
        System.out.println("# FastMPJ Runtime: Starting <"+numToStart+"> daemons...");

        final int requested = numToStart;
        final int daemonPort = port;
        LOG.log(Level.INFO, () -> "Booting daemons: requested=" + requested + ", port=" + daemonPort + ", bootstrap=" + launcher);

        /* Starting the daemons */
        Result result = FMPJBoot.launchDaemons(launcher, machines, port, numToStart, new DaemonConnector(config), config.maxParallel(), detailed, WINDOW_MILLIS);

        System.out.println("# FastMPJ Runtime: Running <"+result.running()+"> daemons of <"+numToStart+">");
        LOG.log(Level.INFO, () -> "Daemons running: running=" + result.running() + ", started=" + result.started() + ", requested=" + requested);
        System.out.println(FMPJRuntimeUtil.getSeparator());

        return result;
    }

    static int run(CommandLine line)
    {
        Launcher launcher = Launchers.select(FMPJConfig.get(), System.getenv());
        List<String> machines = launcher.nodes(CommonOptions.hostfile(line), 1).hostnames();
        int numToStart = Math.min(line.integer("num", machines.size()), machines.size());

        int running = FMPJBoot.bootDaemons(launcher, machines, line.integer("port", DaemonServer.NO_PORT), numToStart, true).running();

        return running == numToStart ? 0 : 1;
    }
}
