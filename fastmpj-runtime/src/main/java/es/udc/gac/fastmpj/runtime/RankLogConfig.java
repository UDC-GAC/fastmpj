package es.udc.gac.fastmpj.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.LogManager;

/**
 * The configuration of java.util.logging in the JVM of a rank, which {@code -Djava.util.logging.config.class}
 * installs when the log starts. The classes of {@code mpi} and {@code xxdev} only use {@link System#getLogger}, and
 * do not depend on the runtime, so this is what gives them the level and the file of {@link FMPJLogging}, before the
 * first of them logs. The rank starts with the user's class and there is no code of the runtime to do it earlier.
 * <p>
 * A configuration class replaces the one that java.util.logging reads by default, so what the JDK (or the
 * {@code java.util.logging.config.file} of the user) says is read first, and the loggers of FastMPJ are configured
 * on top of it. With another backend of {@link System.Logger} (the bridges to SLF4J or Log4j) this class is not used.
 */
public final class RankLogConfig
{
    public RankLogConfig()
    {
        readBaseConfiguration();
        FMPJLogging.configureLoggers();
    }

    /** The file with the configuration that holds for everything that is not FastMPJ: the one of the user, or the default of the JDK. */
    static Path baseConfiguration(String userFile, String javaHome)
    {
        if(userFile != null && !userFile.isBlank())
            return Path.of(userFile);

        return Path.of(javaHome, "conf", "logging.properties");
    }

    private static void readBaseConfiguration()
    {
        String userFile = System.getProperty("java.util.logging.config.file");
        Path file = baseConfiguration(userFile, System.getProperty("java.home", ""));

        try(InputStream in = Files.newInputStream(file))
        {
            LogManager.getLogManager().readConfiguration(in);
        }
        catch(IOException | RuntimeException e)
        {
            // Without the default file of the JDK there is nothing to keep; a file that the user named and cannot be read is worth saying
            if(userFile != null && !userFile.isBlank())
                System.err.println("FastMPJ: the logging configuration " + file + " cannot be read: " + e);
        }
    }
}
