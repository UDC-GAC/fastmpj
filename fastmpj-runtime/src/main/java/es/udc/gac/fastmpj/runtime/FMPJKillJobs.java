package es.udc.gac.fastmpj.runtime;

import java.util.List;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonConnector;
import es.udc.gac.fastmpj.runtime.fmpjdaemon.DaemonServer;
import es.udc.gac.fastmpj.runtime.launcher.Launchers;

final class FMPJKillJobs
{
    static final CommandSpec SPEC = CommandSpec.of("fmpjdkilljobs", "Jobs", "Kill the jobs that run on the FastMPJ daemons of the nodes listed in a hostfile", "[OPTIONS]")
            .option(CommonOptions.hostfile("Options"))
            .option(CommonOptions.number("Options", "Number of daemons whose jobs are killed (default: all the nodes)"))
            .option(CommonOptions.port("Options"))
            .option(OptionSpec.integer("job", "id", 1, "Options", "Kill only the job with this id, as fmpjdtrace lists it (default: all the jobs)"))
            .note("The command needs the secret of the daemons, so it can only kill the jobs of the daemons of its own user.");

    private FMPJKillJobs()
    {}

    /**
     * @param port  the port of the daemons, {@link DaemonServer#NO_PORT} for the configured one
     * @param jobId the job to kill, 0 for all of them
     * @return how many jobs were killed
     */
    static int killJobs(List<String> machines, int numOfDaemons, int port, long jobId)
    {
        FMPJConfig config = FMPJConfig.get();

        if(numOfDaemons == -1 || numOfDaemons > machines.size())
            numOfDaemons = machines.size();

        return killJobs(machines.subList(0, numOfDaemons), port == DaemonServer.NO_PORT ? config.daemonPort() : port, jobId, new DaemonConnector(config), config.maxParallel());
    }

    /** Kills the job, or all the jobs, of the daemon of every machine, {@code maxParallel} at a time, and says what happened to each in the order of the list. */
    static int killJobs(List<String> machines, int port, long jobId, DaemonConnector connector, int maxParallel)
    {
        int[] killed = {0};
        String what = jobId == 0 ? "jobs" : "job " + jobId;

        NodeTasks.forEachOrdered(machines, maxParallel, machine -> DaemonOps.kill(connector, machine, port, jobId), (machine, outcome) ->
        {
            String line = machine+": fmpjd is killing "+what+"...";

            switch(outcome.kind)
            {
                case DONE:
                    killed[0] += outcome.count;

                    if(jobId != 0 && outcome.count == 0)
                        line += "is not possible! (There is no job "+jobId+" in this daemon)";
                    else
                        line += "done!";

                    break;
                case UNKNOWN_HOST:
                    line += "is not possible! (Host "+machine+ " is unknown)";

                    break;
                case REFUSED:
                    line += "is not possible! ("+outcome.detail+")";

                    break;
                default:
                    line += "is not possible! (No fmpjd is running on port "+port+")";
            }

            System.out.println(line);
        });

        return killed[0];
    }

    static int run(CommandLine line)
    {
        List<String> machines = Launchers.select(FMPJConfig.get(), System.getenv()).nodes(CommonOptions.hostfile(line), 1).hostnames();
        long job = line.has("job") ? line.integer("job", 0) : 0;
        int killed = FMPJKillJobs.killJobs(machines, line.integer("num", -1), line.integer("port", DaemonServer.NO_PORT), job);

        // Killing all the jobs of daemons that have none is not a failure; killing one that is nowhere is
        return job != 0 && killed == 0 ? FMPJRuntimeException.EXIT_FAILURE : 0;
    }
}
