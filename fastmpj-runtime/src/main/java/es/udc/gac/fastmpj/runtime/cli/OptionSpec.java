package es.udc.gac.fastmpj.runtime.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import es.udc.gac.fastmpj.runtime.FMPJConfig;

/**
 * One option of a command, declared once: the parser, the validation of its value and the help are all
 * generated from it. Names are written without dashes; the command line accepts them with one or two
 * ({@code -np}, {@code --np}) and, for an option with a value, also as {@code --np=4}.
 */
public final class OptionSpec
{
    /** What an option takes after it. */
    public enum Type
    {
        /** Nothing: it is there or it is not. */
        FLAG,
        /** Any text. */
        STRING,
        /** A whole number within limits. */
        INTEGER,
        /** The port of a daemon. */
        PORT,
        /** One of a fixed set of words. */
        CHOICE,
        /** {@code name=value}; the value is everything after the first {@code =} and may be empty. */
        KEY_VALUE
    }

    private final String name;
    private final Type type;
    private final String group;
    private final String description;
    private String valueName = null;
    private long min = Long.MIN_VALUE, max = Long.MAX_VALUE;
    private List<String> choices = List.of();
    private boolean repeatable = false;
    private final List<String> aliases = new ArrayList<>();
    private final List<String> abbreviations = new ArrayList<>();

    private OptionSpec(String name, Type type, String group, String description)
    {
        this.name = Objects.requireNonNull(name);
        this.type = type;
        this.group = group;
        this.description = description;
    }

    /** An option without value. */
    public static OptionSpec flag(String name, String group, String description)
    {
        return new OptionSpec(name, Type.FLAG, group, description);
    }

    /** An option with a text value; {@code valueName} is how the help calls it ({@code file}, {@code dir}...). */
    public static OptionSpec string(String name, String valueName, String group, String description)
    {
        return new OptionSpec(name, Type.STRING, group, description).valueName(valueName);
    }

    /** An option with a whole number of at least {@code min} as its value. */
    public static OptionSpec integer(String name, String valueName, long min, String group, String description)
    {
        OptionSpec option = new OptionSpec(name, Type.INTEGER, group, description).valueName(valueName);
        option.min = min;
        return option;
    }

    /** An option with the number of a port that a daemon can use as its value. */
    public static OptionSpec port(String name, String group, String description)
    {
        OptionSpec option = new OptionSpec(name, Type.PORT, group, description).valueName("port");
        option.min = FMPJConfig.MIN_DAEMON_PORT;
        option.max = FMPJConfig.MAX_DAEMON_PORT;
        return option;
    }

    /** An option whose value is one of the words. */
    public static OptionSpec choice(String name, List<String> choices, String group, String description)
    {
        OptionSpec option = new OptionSpec(name, Type.CHOICE, group, description).valueName(String.join("|", choices));
        option.choices = List.copyOf(choices);
        return option;
    }

    /** An option whose value is {@code name=value}. */
    public static OptionSpec keyValue(String name, String valueName, String group, String description)
    {
        return new OptionSpec(name, Type.KEY_VALUE, group, description).valueName(valueName);
    }

    private OptionSpec valueName(String valueName)
    {
        this.valueName = valueName;
        return this;
    }

    /** Another name for the option that the help mentions next to it ({@code -hostfile} and {@code -machinefile}). */
    public OptionSpec alias(String... names)
    {
        aliases.addAll(List.of(names));
        return this;
    }

    /** A shortened name ({@code -n} for {@code -np}), which the help lists once at the end instead of in every line. */
    public OptionSpec abbreviation(String... names)
    {
        abbreviations.addAll(List.of(names));
        return this;
    }

    /** The option may appear several times and each value counts ({@code -cp}, {@code -env}); otherwise the last one wins. */
    public OptionSpec repeatable()
    {
        repeatable = true;
        return this;
    }

    /** The name that the commands use to ask for the option and that the help shows. */
    public String name()
    {
        return name;
    }

    public Type type()
    {
        return type;
    }

    public String group()
    {
        return group;
    }

    public String description()
    {
        return description;
    }

    /** How the help calls the value, or null for a flag. */
    public String valueName()
    {
        return valueName;
    }

    public long min()
    {
        return min;
    }

    public long max()
    {
        return max;
    }

    public List<String> choices()
    {
        return choices;
    }

    public boolean isRepeatable()
    {
        return repeatable;
    }

    public List<String> aliases()
    {
        return List.copyOf(aliases);
    }

    public List<String> abbreviations()
    {
        return List.copyOf(abbreviations);
    }

    /** Every name the command line accepts for the option. */
    List<String> allNames()
    {
        List<String> all = new ArrayList<>();
        all.add(name);
        all.addAll(aliases);
        all.addAll(abbreviations);
        return all;
    }
}
