package es.udc.gac.fastmpj.runtime;

import java.io.IOException;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.List;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonClient;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector.Probe;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol.JobInfo;
import es.udc.gac.fastmpj.runtime.launcher.Launchers;

final class FMPJTrace
{
    static volatile boolean OUTPUT = true;
    static final CommandSpec SPEC = CommandSpec.of("fmpjdtrace", "Daemons on several machines", "Tell which of the FastMPJ daemons of the nodes listed in a hostfile are running, and the jobs that they run", "[OPTIONS]")
            .option(CommonOptions.hostfile("Options"))
            .option(CommonOptions.number("Options", "Number of nodes to query (default: all the nodes)"))
            .option(CommonOptions.port("Options"))
            .note("Under each daemon that runs jobs there is a line for each: its id (for fmpjdkilljobs -job), its ranks, when it started and the address of its client.");

    private FMPJTrace()
    {}

    /** What one daemon answered: the lines to print for it and whether it is running. */
    private static final class Answer
    {
        final boolean running;
        final String text;

        Answer(boolean running, String text)
        {
            this.running = running;
            this.text = text;
        }
    }

    private static Answer ask(DaemonConnector connector, String machine, int port)
    {
        try(DaemonClient client = connector.connect(machine, port))
        {
            client.ping();
            StringBuilder text = new StringBuilder("fmpjd running on port "+port);

            for(JobInfo job : client.listJobs())
                text.append("\n  job "+job.id()+": ranks "+job.firstRank()+"-"+job.lastRank()+", started "+Instant.ofEpochMilli(job.startedMillis())+", client "+job.client());

            return new Answer(true, text.toString());
        }
        catch(UnknownHostException e)
        {
            return new Answer(false, "is not possible! (Host "+machine+ " is unknown)");
        }
        catch(IOException e)
        {
            Probe probe = connector.classify(e, machine, port);

            if(probe.status() == Probe.Status.RUNNING)
                return new Answer(true, "fmpjd running on port "+port+" ("+probe.detail()+")");

            if(probe.status() == Probe.Status.REFUSED)
                return new Answer(false, "fmpjd on port "+port+" refused this client: "+probe.detail());

            return new Answer(false, "fmpjd NOT running on port "+port);
        }
    }

    static int traceDaemons(List<String> machines, int numOfDaemons, int port)
    {
        FMPJConfig config = FMPJConfig.get();

        if(numOfDaemons == -1 || numOfDaemons > machines.size())
            numOfDaemons = machines.size();

        return traceDaemons(machines.subList(0, numOfDaemons), port == DaemonServer.NO_PORT ? config.daemonPort() : port, new DaemonConnector(config), config.maxParallel());
    }

    /** Asks the daemon of every machine, {@code maxParallel} at a time, and says what each answered in the order of the list. */
    static int traceDaemons(List<String> machines, int port, DaemonConnector connector, int maxParallel)
    {
        int[] running = {0};

        NodeTasks.forEachOrdered(machines, maxParallel, machine -> ask(connector, machine, port), (machine, answer) ->
        {
            if(answer.running)
                running[0]++;

            if(OUTPUT)
                System.out.println(machine+": "+answer.text);
        });

        return running[0];
    }

    static int run(CommandLine line)
    {
        List<String> machines = Launchers.select(FMPJConfig.get(), System.getenv()).nodes(CommonOptions.hostfile(line), 1).hostnames();
        FMPJTrace.traceDaemons(machines, line.integer("num", -1), line.integer("port", DaemonServer.NO_PORT));
        return 0;
    }
}
