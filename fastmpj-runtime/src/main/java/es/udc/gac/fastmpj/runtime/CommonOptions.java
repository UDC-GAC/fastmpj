package es.udc.gac.fastmpj.runtime;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.OptionSpec;

/** The options that several commands have, so that they are declared (and described) once. */
final class CommonOptions
{
    private CommonOptions()
    {}

    static OptionSpec port(String group)
    {
        return OptionSpec.port("port", group, "Port of the FastMPJ daemons (default: fmpjDaemonPort of runtime.properties)").abbreviation("p");
    }

    /** For the commands that work on the daemons of several nodes, which have no nodes unless they are told or a job scheduler gives them. */
    static OptionSpec hostfile(String group)
    {
        return OptionSpec.string("hostfile", "file", group, "File listing the nodes (required, except under a job scheduler)")
                .alias("machinefile");
    }

    /** For the commands that run a job, which runs on this machine if there are no nodes. */
    static OptionSpec jobHostfile(String group)
    {
        return OptionSpec.string("hostfile", "file", group, "File listing the nodes; without it the job runs on this machine only")
                .alias("machinefile");
    }

    static OptionSpec number(String group, String description)
    {
        return OptionSpec.integer("num", "n", 1, group, description).abbreviation("n");
    }

    /** The port of the command line, or the configured one. */
    static int port(CommandLine line)
    {
        return line.integer("port", FMPJConfig.get().daemonPort());
    }

    /** The hostfile of the command line, null if there was none: no file is read unless the user names it. */
    static String hostfile(CommandLine line)
    {
        return line.has("hostfile") ? line.value("hostfile") : null;
    }
}
