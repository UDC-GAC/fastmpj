package es.udc.gac.fastmpj.runtime.cli;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the help of a command from its {@link CommandSpec}, and the table of commands of the general help.
 * The text is plain: no boxes, no tabs, lines of at most {@value #WIDTH} columns.
 */
public final class HelpFormatter
{
    public static final String DOCUMENTATION = "https://github.com/UDC-GAC/fastmpj";

    static final int WIDTH = 78;
    /** Where the descriptions start: two columns of indentation and the label. */
    private static final int INDENT = 2, LABEL = 24, DESCRIPTION = INDENT + LABEL;

    private HelpFormatter()
    {}

    /** The help of a command, which ends with a line feed. */
    public static String format(CommandSpec spec)
    {
        StringBuilder text = new StringBuilder();
        text.append("Usage: ").append((spec.name() + " " + spec.synopsis()).trim()).append("\n\n");
        text.append(wrap(spec.purpose() + ".", 0, 0)).append('\n');

        for(String note : spec.notes())
            text.append('\n').append(wrap(note, 0, 0)).append('\n');

        Map<String, List<String[]>> groups = new LinkedHashMap<>();

        for(OptionSpec option : spec.options())
            groups.computeIfAbsent(option.group(), group -> new ArrayList<>()).add(new String[] {label(option), describe(option)});

        groups.computeIfAbsent("General", group -> new ArrayList<>()).add(new String[] {"-h, --help", "Show this help and exit"});
        groups.get("General").add(new String[] {"-v, --version", "Show version information and exit"});

        for(Map.Entry<String, List<String[]>> group : groups.entrySet())
        {
            text.append('\n').append(group.getKey()).append('\n');

            for(String[] line : group.getValue())
                text.append(entry(line[0], line[1]));
        }

        text.append('\n').append(wrap("Exit status: " + spec.exitStatus() + ".", 0, 0)).append('\n');

        List<String> shortForms = new ArrayList<>(), targets = new ArrayList<>();

        for(OptionSpec option : spec.options())
        {
            for(String abbreviation : option.abbreviations())
            {
                shortForms.add("-" + abbreviation);
                targets.add("-" + option.name());
            }
        }

        if(!shortForms.isEmpty())
            text.append('\n').append(wrap("Aliases: " + String.join(", ", shortForms) + (shortForms.size() == 1 ? " is a shortened form of " : " are shortened forms of ")
                    + String.join(", ", targets) + ".", 0, 0)).append('\n');

        text.append("Documentation: ").append(DOCUMENTATION).append('\n');
        return text.toString();
    }

    /** The general help: every command with what it does, by category. */
    public static String formatCommands(List<CommandSpec> commands)
    {
        Map<String, List<CommandSpec>> categories = new LinkedHashMap<>();

        for(CommandSpec command : commands)
            categories.computeIfAbsent(command.category(), category -> new ArrayList<>()).add(command);

        StringBuilder text = new StringBuilder("FastMPJ commands\n");

        for(Map.Entry<String, List<CommandSpec>> category : categories.entrySet())
        {
            text.append('\n').append(category.getKey()).append('\n');

            for(CommandSpec command : category.getValue())
                text.append(entry(command.name(), command.purpose()));
        }

        text.append("\nRun a command with -h to see its options.\n");
        text.append("Documentation: ").append(DOCUMENTATION).append('\n');
        return text.toString();
    }

    private static String label(OptionSpec option)
    {
        return option.valueName() == null ? "-" + option.name() : "-" + option.name() + " <" + option.valueName() + ">";
    }

    private static String describe(OptionSpec option)
    {
        if(option.aliases().isEmpty())
            return option.description();

        StringBuilder aliases = new StringBuilder();

        for(String alias : option.aliases())
            aliases.append(aliases.length() == 0 ? "" : ", ").append('-').append(alias);

        // One pair of parentheses is enough: "(default: machines; alias: -machinefile)"
        if(option.description().endsWith(")"))
            return option.description().substring(0, option.description().length() - 1) + "; alias: " + aliases + ")";

        return option.description() + " (alias: " + aliases + ")";
    }

    /** A label and its description; a label that does not leave room for the description takes a line for itself. */
    private static String entry(String label, String description)
    {
        StringBuilder line = new StringBuilder(" ".repeat(INDENT)).append(label);

        if(label.length() >= LABEL - 1)
            return line.append('\n').append(wrap(description, DESCRIPTION, DESCRIPTION)).append('\n').toString();

        line.append(" ".repeat(DESCRIPTION - line.length()));
        return line.append(wrap(description, DESCRIPTION, DESCRIPTION).substring(DESCRIPTION)).append('\n').toString();
    }

    /** Breaks the words of a text into lines of at most {@value #WIDTH} columns; the continuation lines are indented. */
    private static String wrap(String text, int firstIndent, int indent)
    {
        StringBuilder result = new StringBuilder();
        StringBuilder line = new StringBuilder(" ".repeat(firstIndent));
        boolean empty = true;

        for(String word : text.split(" "))
        {
            if(!empty && line.length() + 1 + word.length() > WIDTH)
            {
                result.append(line).append('\n');
                line = new StringBuilder(" ".repeat(indent));
                empty = true;
            }

            line.append(empty ? "" : " ").append(word);
            empty = false;
        }

        return result.append(line).toString();
    }
}
