package es.udc.gac.fastmpj.runtime.cli;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a command accepts, declared once. {@link CommandParser} reads a command line with it and
 * {@link HelpFormatter} writes the help of the command from it, so they cannot disagree.
 */
public final class CommandSpec
{
    private final String name;
    private final String category;
    private final String purpose;
    private final String synopsis;
    private final List<OptionSpec> options = new ArrayList<>();
    private final Map<String, OptionSpec> byName = new LinkedHashMap<>();
    private final List<String> terminators = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private String exitStatus = "0 success, 1 failure, 2 usage error, 3 configuration error";

    private CommandSpec(String name, String category, String purpose, String synopsis)
    {
        this.name = name;
        this.category = category;
        this.purpose = purpose;
        this.synopsis = synopsis;
    }

    /**
     * @param name      the command as the user types it ({@code fmpjdscan})
     * @param category  the heading under which the general help lists it
     * @param purpose   what it does, in a sentence without the final period: the line of the general help and the
     *                  first line of its own help
     * @param synopsis  what follows the name in the usage line ({@code [OPTIONS]})
     */
    public static CommandSpec of(String name, String category, String purpose, String synopsis)
    {
        return new CommandSpec(name, category, purpose, synopsis);
    }

    public CommandSpec option(OptionSpec option)
    {
        options.add(option);

        for(String optionName : option.allNames())
        {
            if(byName.put(optionName, option) != null)
                throw new IllegalArgumentException("The option " + optionName + " of " + name + " is declared twice");
        }

        return this;
    }

    /**
     * Makes it a launcher of an application: the options that name the application end the options of the command,
     * everything after them belongs to the application, and what is not recognized before them is for the JVM.
     */
    public CommandSpec endsWithAnyOf(String... optionNames)
    {
        terminators.addAll(List.of(optionNames));
        return this;
    }

    /** A paragraph of the help, after the first line and before the options. */
    public CommandSpec note(String paragraph)
    {
        notes.add(paragraph);
        return this;
    }

    /** Replaces the exit codes that the help lists (for a command that does not follow the general ones). */
    public CommandSpec exitStatus(String text)
    {
        exitStatus = text;
        return this;
    }

    public String name()
    {
        return name;
    }

    public String category()
    {
        return category;
    }

    public String purpose()
    {
        return purpose;
    }

    public String synopsis()
    {
        return synopsis;
    }

    public List<OptionSpec> options()
    {
        return List.copyOf(options);
    }

    public List<String> notes()
    {
        return List.copyOf(notes);
    }

    public String exitStatus()
    {
        return exitStatus;
    }

    /** True if the command launches an application, see {@link #endsWithAnyOf}. */
    public boolean isLauncher()
    {
        return !terminators.isEmpty();
    }

    Set<String> terminators()
    {
        return Set.copyOf(terminators);
    }

    OptionSpec find(String optionName)
    {
        return byName.get(optionName);
    }
}
