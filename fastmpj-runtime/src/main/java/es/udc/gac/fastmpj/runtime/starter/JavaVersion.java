package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The version of the JVM that a command is going to start. It is read from the file {@code release} of the JDK that the command
 * belongs to, and not by running {@code java -version}, which would take longer than starting the rank. Whenever it cannot be
 * known the answer is -1 and nothing is assumed.
 */
final class JavaVersion
{
    private static final Pattern RELEASE_VERSION = Pattern.compile("^JAVA_VERSION=\"([^\"]*)\"", Pattern.MULTILINE);

    private JavaVersion()
    {}

    /** The major version of the Java that a command names, looking in the PATH of this process if it is only a name; -1 if it is not known. */
    static int major(String javaCommand)
    {
        return major(javaCommand, System.getenv("PATH"));
    }

    /** As {@link #major(String)}, with the PATH that the command is looked for in. */
    static int major(String javaCommand, String path)
    {
        try
        {
            Path executable = locate(javaCommand, path);

            if(executable == null)
                return -1;

            // /usr/bin/java is usually a link, of one step or several, to the java of a JDK that is somewhere else
            Path bin = (Files.exists(executable) ? executable.toRealPath() : executable).getParent();
            Path home = bin == null ? null : bin.getParent();

            return home == null ? -1 : ofHome(home);
        }
        catch(IOException | RuntimeException e)
        {
            return -1;
        }
    }

    private static Path locate(String javaCommand, String path)
    {
        // A path is taken as it is: what tells the version is the release file of its JDK, which can be there without the program
        if(javaCommand.indexOf(File.separatorChar) >= 0)
            return Path.of(javaCommand);

        if(path == null)
            return null;

        for(String directory : path.split(File.pathSeparator))
        {
            if(directory.isEmpty())
                continue;

            Path candidate = Path.of(directory, javaCommand);

            if(Files.isRegularFile(candidate) && Files.isExecutable(candidate))
                return candidate;
        }

        return null;
    }

    private static int ofHome(Path home) throws IOException
    {
        Path release = home.resolve("release");

        if(!Files.isRegularFile(release))
            return -1;

        Matcher version = RELEASE_VERSION.matcher(Files.readString(release));
        return version.find() ? parseMajor(version.group(1)) : -1;
    }

    /** {@code 21.0.2} and {@code 24-ea} are 21 and 24, and {@code 1.8.0_302} is 8, as Java numbered its versions until 9. */
    static int parseMajor(String version)
    {
        String text = version.trim();
        Matcher number = Pattern.compile("^(\\d+)(?:[.+\\-_].*)?$").matcher(text);

        if(!number.matches())
            return -1;

        int first = Integer.parseInt(number.group(1));

        if(first != 1)
            return first;

        Matcher second = Pattern.compile("^1\\.(\\d+)(?:[.+\\-_].*)?$").matcher(text);
        return second.matches() ? Integer.parseInt(second.group(1)) : -1;
    }
}
