package es.udc.gac.fastmpj.runtime.cli;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What {@link CommandParser} found in a command line. The values were validated while it was parsed. */
public final class CommandLine
{
    private final Map<String, List<String>> values = new LinkedHashMap<>();
    private final List<String> jvmArguments = new ArrayList<>();
    private final List<String> applicationArguments = new ArrayList<>();
    private boolean helpRequested = false;
    private boolean versionRequested = false;

    /** True if the option was given (a flag, or an option with a value). */
    public boolean has(String name)
    {
        return values.containsKey(name);
    }

    /** The value of an option, or null if it was not given; if it was given several times, the last one. */
    public String value(String name)
    {
        List<String> list = values.get(name);
        return list == null ? null : list.get(list.size() - 1);
    }

    /** Every value of an option in the order they were given, empty if it was not given. */
    public List<String> values(String name)
    {
        return List.copyOf(values.getOrDefault(name, List.of()));
    }

    /** The number or port that an option has as its value, or the default if it was not given. */
    public int integer(String name, int defaultValue)
    {
        String value = value(name);
        return value == null ? defaultValue : Integer.parseInt(value);
    }

    /** The options that a launcher does not recognize before the application, which are for the JVM. */
    public List<String> jvmArguments()
    {
        return List.copyOf(jvmArguments);
    }

    /** What follows the application of a launcher. */
    public List<String> applicationArguments()
    {
        return List.copyOf(applicationArguments);
    }

    public boolean helpRequested()
    {
        return helpRequested;
    }

    public boolean versionRequested()
    {
        return versionRequested;
    }

    void add(String name, String value)
    {
        values.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
    }

    void replace(String name, String value)
    {
        List<String> list = new ArrayList<>();
        list.add(value);
        values.put(name, list);
    }

    void addJvmArgument(String argument)
    {
        jvmArguments.add(argument);
    }

    void addApplicationArgument(String argument)
    {
        applicationArguments.add(argument);
    }

    void requestHelp()
    {
        helpRequested = true;
    }

    void requestVersion()
    {
        versionRequested = true;
    }
}
