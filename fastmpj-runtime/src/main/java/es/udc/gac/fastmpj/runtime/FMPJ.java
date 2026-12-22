package es.udc.gac.fastmpj.runtime;

import java.io.PrintStream;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.runtime.cli.CommandLine;
import es.udc.gac.fastmpj.runtime.cli.CommandParser;
import es.udc.gac.fastmpj.runtime.cli.CommandSpec;
import es.udc.gac.fastmpj.runtime.cli.HelpFormatter;

/**
 * The single entry point of the runtime. The scripts of {@code bin/} run {@code FMPJ <command> [ARGS]}, so
 * that what a process is (a daemon, a job, a management command) is told by an argument of its command
 * line and not by the name of its class.
 * <p>
 * This is also the only place where the process ends: the commands return their exit code or throw an
 * {@link FMPJRuntimeException}, which carries the code of the failure.
 * <ul>
 * <li>0: success, also for {@code -h} and {@code -v}</li>
 * <li>1: the operation failed</li>
 * <li>2: the command line is wrong ({@link FMPJUsageException})</li>
 * <li>3: the installation or its configuration cannot be used ({@link FMPJConfigException})</li>
 * </ul>
 * (127, java not found, is the exit code of the scripts, which fail before the JVM exists.) Help and
 * version go to the standard output; errors go to the standard error, as a line and without a stack
 * trace unless the exception is unexpected.
 */
public final class FMPJ
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJ.class);

    /** What a command does once its command line has been read. */
    private interface Runner
    {
        int run(CommandLine line) throws Exception;
    }

    private static final class Command
    {
        final String subcommand;
        final CommandSpec spec;
        final Runner runner;
        /** False for the commands that do not read the installation, which can then be used to find out what is wrong with it. */
        final boolean needsConfig;

        Command(String subcommand, CommandSpec spec, Runner runner)
        {
            this(subcommand, spec, runner, true);
        }

        Command(String subcommand, CommandSpec spec, Runner runner, boolean needsConfig)
        {
            this.subcommand = subcommand;
            this.spec = spec;
            this.runner = runner;
            this.needsConfig = needsConfig;
        }
    }

    /** In the order of the general help. */
    private static final List<Command> COMMANDS = List.of(
            new Command("run", JobRunner.RUN_SPEC, JobRunner::run),
            new Command("exec", JobRunner.EXEC_SPEC, JobRunner::exec),
            new Command("killjobs", FMPJKillJobs.SPEC, FMPJKillJobs::run),
            new Command("daemon", FMPJRunDaemon.SPEC, FMPJRunDaemon::run),
            new Command("stop", FMPJStopDaemon.SPEC, FMPJStopDaemon::run),
            new Command("scan", FMPJDaemonScan.SPEC, FMPJDaemonScan::run),
            new Command("boot", FMPJBoot.SPEC, FMPJBoot::run),
            new Command("allexit", FMPJAllExit.SPEC, FMPJAllExit::run),
            new Command("trace", FMPJTrace.SPEC, FMPJTrace::run),
            new Command("help", FMPJHelp.SPEC, FMPJHelp::run, false));

    private FMPJ()
    {}

    public static void main(String[] args)
    {
        System.exit(execute(args, System.out, System.err));
    }

    /** The specification of every command, in the order of the general help. */
    static List<CommandSpec> specs()
    {
        List<CommandSpec> specs = new ArrayList<>();

        for(Command command : COMMANDS)
            specs.add(command.spec);

        return specs;
    }

    /**
     * Runs a command and returns its exit code. The help, the version and the errors of the command line are
     * written to {@code out} and {@code err}; what the commands themselves print goes to the standard output.
     */
    static int execute(String[] args, PrintStream out, PrintStream err)
    {
        Command command = args.length == 0 ? null : find(args[0]);

        if(command == null)
        {
            err.println("Usage: FMPJ <command> [ARGS]");
            err.println(args.length == 0 ? "The commands are: " + subcommands() : "Unknown command '" + args[0] + "'. The commands are: " + subcommands());
            return FMPJUsageException.EXIT_USAGE;
        }

        String[] rest = Arrays.copyOfRange(args, 1, args.length);

        try
        {
            LOG.log(Level.DEBUG, () -> "Command started: command=" + command.spec.name() + ", arguments=" + FMPJLogging.hideEnvironmentValues(rest));

            CommandLine line = CommandParser.parse(command.spec, rest);

            if(line.helpRequested())
            {
                out.print(HelpFormatter.format(command.spec));
                return 0;
            }

            // An installation or a configuration file that cannot be used is reported before anything else is done
            if(command.needsConfig || line.versionRequested())
                FMPJConfig.get();

            if(line.versionRequested())
            {
                out.print(FMPJRuntimeUtil.versionText());
                return 0;
            }

            return command.runner.run(line);
        }
        catch(FMPJRuntimeException e)
        {
            err.println(command.spec.name() + ": " + e.getMessage());

            if(e instanceof FMPJUsageException)
                err.println("Try '" + command.spec.name() + " -h' for more information.");
            else
                LOG.log(Level.DEBUG, "The command failed: command=" + command.spec.name() + ", exit code=" + e.exitCode(), e);

            return e.exitCode();
        }
        catch(Exception e)
        {
            LOG.log(Level.ERROR, () -> "The command failed with an unexpected error: command=" + command.spec.name(), e);
            err.println(command.spec.name() + ": Unexpected error, please report it at https://github.com/UDC-GAC/fastmpj/issues");
            e.printStackTrace(err);
            return FMPJRuntimeException.EXIT_FAILURE;
        }
    }

    /**
     * For the starters of the ranks, which run in processes of their own and so have a {@code main} of their
     * own: checks the configuration, runs the body and ends the process with the exit code of an
     * {@link FMPJRuntimeException}.
     */
    public static void runMain(String name, Runnable body)
    {
        try
        {
            FMPJConfig.get();
            body.run();
        }
        catch(FMPJRuntimeException e)
        {
            System.err.println(name + ": " + e.getMessage());
            System.exit(e.exitCode());
        }
    }

    private static Command find(String subcommand)
    {
        for(Command command : COMMANDS)
        {
            if(command.subcommand.equals(subcommand))
                return command;
        }

        return null;
    }

    private static String subcommands()
    {
        List<String> names = new ArrayList<>();

        for(Command command : COMMANDS)
            names.add(command.subcommand);

        return String.join(", ", names);
    }
}
