package es.udc.gac.fastmpj.runtime.cli;

import es.udc.gac.fastmpj.runtime.FMPJUsageException;

/**
 * Reads a command line with the {@link CommandSpec} of its command.
 * <p>
 * Every option is accepted with one or two dashes, and one with a value also as {@code --name=value}; the value
 * is taken as it is, even if it starts with a dash ({@code -np -3} is reported as a wrong number, not as a
 * missing value). {@code -h|--help} and {@code -v|-V|--version} exist in every command and stop the parsing at once.
 * <p>
 * An unknown option is an error, except for a launcher ({@link CommandSpec#endsWithAnyOf}): there, what is
 * not recognized before the application goes to the JVM and everything after it goes to the application.
 */
public final class CommandParser
{
    private CommandParser()
    {}

    /** @throws FMPJUsageException if the command line is not valid for the command */
    public static CommandLine parse(CommandSpec spec, String[] args)
    {
        CommandLine line = new CommandLine();
        boolean application = false;

        for(int i = 0; i < args.length; i++)
        {
            String argument = args[i];

            if(application)
            {
                line.addApplicationArgument(argument);
                continue;
            }

            if(!argument.startsWith("-") || argument.equals("-"))
            {
                throw new FMPJUsageException(spec.isLauncher() ? "unexpected argument '" + argument + "' before the application (-class or -jar)"
                        : "unexpected argument '" + argument + "'");
            }

            boolean longForm = argument.startsWith("--");
            String name = argument.substring(longForm ? 2 : 1);
            String inline = null;
            int equals = name.indexOf('=');

            if(longForm && equals > 0)
            {
                inline = name.substring(equals + 1);
                name = name.substring(0, equals);
            }

            switch(name)
            {
                case "h": case "help":
                    line.requestHelp();
                    return line;

                case "v": case "V": case "version":
                    line.requestVersion();
                    return line;

                default:
                    break;
            }

            OptionSpec option = spec.find(name);

            if(option == null)
            {
                if(spec.isLauncher())
                {
                    line.addJvmArgument(argument);
                    continue;
                }

                throw new FMPJUsageException("unknown option '" + argument + "'");
            }

            if(option.type() == OptionSpec.Type.FLAG)
            {
                if(inline != null)
                    throw new FMPJUsageException("option '" + argument.substring(0, argument.indexOf('=')) + "' does not take a value");

                line.add(option.name(), "");
                continue;
            }

            String value = inline;

            if(value == null)
            {
                if(i + 1 >= args.length)
                    throw new FMPJUsageException("option '" + argument + "' needs a value");

                value = args[++i];
            }

            String shown = argument.contains("=") && inline != null ? argument.substring(0, argument.indexOf('=')) : argument;
            validate(option, shown, value);

            if(option.isRepeatable())
                line.add(option.name(), value);
            else
                line.replace(option.name(), value);

            if(spec.terminators().contains(option.name()))
                application = true;
        }

        return line;
    }

    private static void validate(OptionSpec option, String shown, String value)
    {
        String expected = null;

        switch(option.type())
        {
            case INTEGER:
            case PORT:
                try
                {
                    long number = Long.parseLong(value.trim());

                    if(number < option.min() || number > option.max())
                        expected = option.type() == OptionSpec.Type.PORT ? "a port number between " + option.min() + " and " + option.max()
                                : "a whole number of at least " + option.min();
                }
                catch(NumberFormatException e)
                {
                    expected = option.type() == OptionSpec.Type.PORT ? "a port number between " + option.min() + " and " + option.max()
                            : "a whole number of at least " + option.min();
                }
                break;

            case CHOICE:
                if(!option.choices().contains(value))
                    expected = "one of: " + String.join(", ", option.choices());
                break;

            case KEY_VALUE:
                // A name alone is allowed: what it takes its value from is up to the command
                if(value.isEmpty() || value.charAt(0) == '=')
                    expected = option.valueName();
                break;

            default:
                break;
        }

        if(expected != null)
            throw new FMPJUsageException("invalid value '" + value + "' for " + shown + " (expected " + expected + ")");
    }
}
