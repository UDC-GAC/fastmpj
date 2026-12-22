package es.udc.gac.fastmpj.runtime;

import java.util.List;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.launcher.Launchers;

final class FMPJAllExit
{
    static volatile boolean DETAILED_OUTPUT = true;
    static final CommandSpec SPEC = CommandSpec.of("fmpjdallexit", "Daemons on several machines", "Stop the FastMPJ daemons of the nodes listed in a hostfile", "[OPTIONS]")
            .option(CommonOptions.hostfile("Options"))
            .option(CommonOptions.number("Options", "Number of daemons to stop (default: all the nodes)"))
            .option(CommonOptions.port("Options"));

    private FMPJAllExit()
    {}


    private static void printMessage(String message)
    {
        if(FMPJAllExit.DETAILED_OUTPUT)
            System.out.print(message);
    }

    static int stopDaemons(List<String> machines, int port, int numToShutdown) throws FMPJRuntimeException
    {
        if(numToShutdown == 0)
            return 0;

        FMPJConfig config = FMPJConfig.get();

        return stopDaemons(machines.subList(0, numToShutdown), port == DaemonServer.NO_PORT ? config.daemonPort() : port, new DaemonConnector(config), config.maxParallel());
    }

    /** Stops the daemon of every machine, {@code maxParallel} at a time, and says what happened to each in the order of the list. */
    static int stopDaemons(List<String> machines, int port, DaemonConnector connector, int maxParallel)
    {
        int[] stopped = {0};

        System.out.println(FMPJRuntimeUtil.getSeparator());
        System.out.println("# FastMPJ Runtime: Stopping <"+machines.size()+"> daemons...");

        NodeTasks.forEachOrdered(machines, maxParallel, machine -> DaemonOps.stop(connector, machine, port), (machine, outcome) ->
        {
            String line = machine+": Stopping fmpjd on port "+port+"...";

            switch(outcome.kind)
            {
                case DONE:
                    line += "stopped\n";
                    stopped[0]++;
                    break;
                case UNKNOWN_HOST:
                    line += "is not possible! (Host "+machine+" is unknown)\n";
                    break;
                case REFUSED:
                    line += "is not possible! ("+outcome.detail+")\n";
                    break;
                default:
                    line += "is not possible! (No fmpjd is running on port "+port+")\n";
            }

            FMPJAllExit.printMessage(line);
        });

        System.out.println("# FastMPJ Runtime: Stopped <"+stopped[0]+"> daemons of <"+machines.size()+">");
        System.out.println(FMPJRuntimeUtil.getSeparator());

        return stopped[0];
    }

    static int run(CommandLine line)
    {
        List<String> machines = Launchers.select(FMPJConfig.get(), System.getenv()).nodes(CommonOptions.hostfile(line), 1).hostnames();
        int numToShutdown = Math.min(line.integer("num", machines.size()), machines.size());

        int stopped = FMPJAllExit.stopDaemons(machines, line.integer("port", DaemonServer.NO_PORT), numToShutdown);

        return stopped == numToShutdown ? 0 : 1;
    }
}
