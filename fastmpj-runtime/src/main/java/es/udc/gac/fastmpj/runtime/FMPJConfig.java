package es.udc.gac.fastmpj.runtime;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * The configuration of the runtime: where FastMPJ is installed, which Java runs the processes and the
 * values of {@code conf/runtime.properties}. It is immutable and is read once ({@link #get()}).
 * <p>
 * The installation is the {@code fmpj.home} system property or, if it is not set, the {@code FMPJ_HOME}
 * environment variable. Without either it is deduced from the location of {@code runtime.jar}
 * ({@code <home>/lib/runtime.jar}). A value that is given but is not an installation is an error: it is not
 * replaced by the deduced one, which would hide the mistake.
 * <p>
 * The file {@code runtime.properties} that is packaged next to this class holds the default values; the
 * one in the {@code conf} directory of the installation overrides the keys that it defines, and it may be
 * missing.
 */
public final class FMPJConfig
{
    public static final String HOME_PROPERTY = "fmpj.home";

    /** The directory of the log that the user asked for with a system property, which takes precedence over {@code fmpjLogDir}. */
    public static final String LOG_DIR_PROPERTY = "fmpj.log.dir";
    public static final String HOME_VARIABLE = "FMPJ_HOME";

    /** The ports that a daemon can use: the ones below 1025 are reserved for privileged processes. */
    public static final int MIN_DAEMON_PORT = 1025, MAX_DAEMON_PORT = 65535;

    static final String FILE_NAME = "runtime.properties";
    static final String DAEMON_PORT_KEY = "fmpjDaemonPort";
    static final String DAEMON_KEY = "fmpjDaemon";
    static final String BOOTSTRAP_KEY = "fmpjBootstrap";
    static final String DAEMON_JVM_OPTS_KEY = "fmpjDaemonJvmOpts";
    static final String DEBUG_KEY = "fmpjDebug";
    static final String LOG_LEVEL_KEY = "fmpjLogLevel";
    static final String LOG_DIR_KEY = "fmpjLogDir";
    static final String HEARTBEAT_KEY = "fmpjHeartbeatInterval";
    static final String TIMEOUT_KEY = "fmpjDaemonTimeout";
    static final String CLAIM_TIMEOUT_KEY = "fmpjDaemonClaimTimeout";
    static final String MAX_CONNECTIONS_KEY = "fmpjDaemonMaxConnections";
    static final String MAX_PARALLEL_KEY = "fmpjMaxParallel";
    static final String BIND_KEY = "fmpjDaemonBind";
    static final String SECRET_FILE_KEY = "fmpjSecretFile";

    /** A connection that is silent for this many heartbeat intervals is given up for lost. */
    public static final int HEARTBEATS_BEFORE_LOSS = 3;

    private static volatile FMPJConfig current;

    private final String fmpjHome;
    private final String javaHome;
    private final String javaCommand;
    private final String ibvxHome;
    private final String libDir;
    private final String binDir;
    private final String homeLogDir;
    private final String ibvxLibDir;
    private final int daemonPort;
    private final int daemon;
    private final String bootstrap;
    private final String daemonJvmOpts;
    private final System.Logger.Level logLevel;
    private final String logDirSetting;
    private final int heartbeatInterval;
    private final int daemonTimeout;
    private final int daemonClaimTimeout;
    private final int daemonMaxConnections;
    private final int maxParallel;
    private final String daemonBind;
    private final Path secretFile;

    private FMPJConfig(String fmpjHome, String javaHome, String ibvxHome, Map<String, String> properties, String file)
    {
        String slash = File.separator;
        this.fmpjHome = fmpjHome;
        this.libDir = fmpjHome + slash + "lib" + slash;
        this.binDir = fmpjHome + slash + "bin" + slash;
        this.homeLogDir = fmpjHome + slash + "logs" + slash;
        this.javaHome = javaHome;
        this.javaCommand = javaHome == null ? "java" : javaHome + slash + "bin" + slash + "java";
        this.ibvxHome = ibvxHome == null ? fmpjHome : ibvxHome;
        this.ibvxLibDir = ibvxHome == null ? libDir : ibvxHome + slash + "lib" + slash;
        this.daemonPort = integer(properties, DAEMON_PORT_KEY, file, MIN_DAEMON_PORT, MAX_DAEMON_PORT,
                "a port number (" + MIN_DAEMON_PORT + "-" + MAX_DAEMON_PORT + ")");
        this.daemon = integer(properties, DAEMON_KEY, file, Integer.MIN_VALUE, Integer.MAX_VALUE, "an integer");
        this.bootstrap = properties.get(BOOTSTRAP_KEY).trim();
        this.daemonJvmOpts = properties.get(DAEMON_JVM_OPTS_KEY).trim();
        this.logLevel = logLevel(properties, file);
        this.logDirSetting = properties.get(LOG_DIR_KEY).trim();
        this.heartbeatInterval = integer(properties, HEARTBEAT_KEY, file, 1, 3600, "a number of seconds (1-3600)");
        this.daemonTimeout = integer(properties, TIMEOUT_KEY, file, 1, 3600, "a number of seconds (1-3600)");
        this.daemonClaimTimeout = integer(properties, CLAIM_TIMEOUT_KEY, file, 1, 3600, "a number of seconds (1-3600)");
        this.daemonMaxConnections = integer(properties, MAX_CONNECTIONS_KEY, file, 1, 100000, "a number of connections (1-100000)");
        this.maxParallel = integer(properties, MAX_PARALLEL_KEY, file, 1, 1000, "a number of nodes (1-1000)");
        this.daemonBind = properties.get(BIND_KEY).trim();

        String secret = properties.get(SECRET_FILE_KEY).trim();
        this.secretFile = secret.isEmpty() ? Path.of(System.getProperty("user.home"), ".fastmpj", "secret") : Path.of(fmpjHome).resolve(secret);
    }

    /**
     * The configuration of this process, read on the first call. A failure is not remembered: the
     * exception is thrown again on every call, with the same message.
     *
     * @throws FMPJConfigException if the installation is not valid or a file cannot be read
     */
    public static FMPJConfig get()
    {
        FMPJConfig config = current;

        if(config == null)
        {
            synchronized(FMPJConfig.class)
            {
                if(current == null)
                    current = load(System.getProperty(HOME_PROPERTY), System.getenv(), deduceHome());

                config = current;
            }
        }

        return config;
    }

    /**
     * @param homeProperty the value of the {@code fmpj.home} system property, or null
     * @param env          the environment (FMPJ_HOME, JAVA_HOME and IBVX_HOME are read from it)
     * @param deducedHome  the installation deduced from the location of the jar, or null
     */
    public static FMPJConfig load(String homeProperty, Map<String, String> env, Path deducedHome)
    {
        String home;

        if(isSet(homeProperty))
            home = checkHome(homeProperty, "the -D" + HOME_PROPERTY + " option");
        else if(isSet(env.get(HOME_VARIABLE)))
            home = checkHome(env.get(HOME_VARIABLE), "FMPJ_HOME");
        else if(deducedHome != null)
            home = deducedHome.toString();
        else
            throw new FMPJConfigException("FMPJ_HOME is not set and the installation could not be deduced from the location of "
                    + "runtime.jar: set the FMPJ_HOME environment variable or the -D" + HOME_PROPERTY + " option");

        Properties merged = new Properties();

        try(InputStream defaults = FMPJConfig.class.getResourceAsStream(FILE_NAME))
        {
            if(defaults == null)
                throw new FMPJConfigException("The default configuration " + FILE_NAME + " is missing from the FastMPJ runtime jar");

            merged.load(defaults);
        }
        catch(IOException e)
        {
            throw new FMPJConfigException("Cannot read the default configuration " + FILE_NAME + ": " + e, e);
        }

        Path file = Path.of(home, "conf", FILE_NAME);

        if(Files.isRegularFile(file))
        {
            try(InputStream in = Files.newInputStream(file))
            {
                merged.load(in);
            }
            catch(IOException | IllegalArgumentException e)
            {
                // IllegalArgumentException: Properties.load rejects a malformed Unicode escape
                throw new FMPJConfigException("Cannot read the configuration file " + file + ": " + e.getMessage(), e);
            }
        }

        Map<String, String> properties = new HashMap<>();

        for(String key : merged.stringPropertyNames())
            properties.put(key, merged.getProperty(key));

        return new FMPJConfig(home, isSet(env.get("JAVA_HOME")) ? env.get("JAVA_HOME") : null,
                isSet(env.get("IBVX_HOME")) ? env.get("IBVX_HOME") : null, properties, file.toString());
    }

    /**
     * The installation that holds runtime.jar, or null if the classes do not come from
     * {@code <home>/lib/runtime.jar} (for example when they are run from a build directory).
     */
    static Path deduceHome()
    {
        try
        {
            CodeSource source = FMPJConfig.class.getProtectionDomain().getCodeSource();

            if(source == null)
                return null;

            Path jar = Path.of(source.getLocation().toURI());
            Path lib = jar.getParent();

            if(!Files.isRegularFile(jar) || lib == null || !lib.getFileName().toString().equals("lib") || lib.getParent() == null)
                return null;

            return lib.getParent();
        }
        catch(URISyntaxException | IllegalArgumentException | SecurityException e)
        {
            return null;
        }
    }

    private static String checkHome(String home, String source)
    {
        if(!Files.isDirectory(Path.of(home, "lib")))
            throw new FMPJConfigException("FMPJ_HOME is not valid: " + source + " is " + home + ", which is not a FastMPJ installation "
                    + "(the lib directory was not found)");

        return home;
    }

    private static boolean isSet(String value)
    {
        return value != null && !value.isBlank();
    }

    private static System.Logger.Level logLevel(Map<String, String> properties, String file)
    {
        String name = properties.get(LOG_LEVEL_KEY).trim();
        System.Logger.Level level;

        switch(name.toLowerCase(Locale.ROOT))
        {
            case "off": level = System.Logger.Level.OFF; break;
            case "error": level = System.Logger.Level.ERROR; break;
            case "warn": level = System.Logger.Level.WARNING; break;
            case "info": level = System.Logger.Level.INFO; break;
            case "debug": level = System.Logger.Level.DEBUG; break;
            case "trace": level = System.Logger.Level.TRACE; break;
            default:
                throw new FMPJConfigException("Invalid value of " + LOG_LEVEL_KEY + " ('" + name + "') in " + file
                        + ": off, error, warn, info, debug or trace is expected");
        }

        // The old switch means "at least debug"; a more detailed level is kept
        if(Boolean.parseBoolean(String.valueOf(properties.get(DEBUG_KEY)).trim()) && level.getSeverity() > System.Logger.Level.DEBUG.getSeverity())
            level = System.Logger.Level.DEBUG;

        return level;
    }

    private static int integer(Map<String, String> properties, String key, String file, int min, int max, String expected)
    {
        String value = properties.get(key).trim();

        try
        {
            int number = Integer.parseInt(value);

            if(number >= min && number <= max)
                return number;
        }
        catch(NumberFormatException e)
        {
            // Reported below, like a number out of range
        }

        throw new FMPJConfigException("Invalid value of " + key + " ('" + value + "') in " + file + ": " + expected + " is expected");
    }

    /** The installation of FastMPJ. */
    public String fmpjHome()
    {
        return fmpjHome;
    }

    /** The jars and native libraries; it ends with the file separator. */
    public String libDir()
    {
        return libDir;
    }

    /** The scripts; it ends with the file separator. */
    public String binDir()
    {
        return binDir;
    }

    /** The logs directory of the installation, where the log goes by default; it ends with the file separator. */
    public String homeLogDir()
    {
        return homeLogDir;
    }

    /** JAVA_HOME, or null if it is not set. */
    public String javaHome()
    {
        return javaHome;
    }

    /** {@code $JAVA_HOME/bin/java}, or just {@code java} (the one in the PATH of each machine) if JAVA_HOME is not set. */
    public String javaCommand()
    {
        return javaCommand;
    }

    /** IBVX_HOME, which is {@link #fmpjHome()} unless the variable is set. */
    public String ibvxHome()
    {
        return ibvxHome;
    }

    /** The native libraries of IBVX; it ends with the file separator and is {@link #libDir()} unless IBVX_HOME is set. */
    public String ibvxLibDir()
    {
        return ibvxLibDir;
    }

    /** Port of the daemons (fmpjDaemonPort). */
    public int daemonPort()
    {
        return daemonPort;
    }

    /** Implementation of the daemons (fmpjDaemon). */
    public int daemon()
    {
        return daemon;
    }

    /** Bootstrap method that launches the daemons (fmpjBootstrap). */
    public String bootstrap()
    {
        return bootstrap;
    }

    /** JVM options of the daemons and of the utilities of the runtime (fmpjDaemonJvmOpts). */
    public String daemonJvmOpts()
    {
        return daemonJvmOpts;
    }

    /** Level of the log (fmpjLogLevel, or at least DEBUG with fmpjDebug); OFF means that nothing is logged. */
    public System.Logger.Level logLevel()
    {
        return logLevel;
    }

    /** The directory that the user asked for the log files (fmpjLogDir), or an empty string. */
    public String logDirSetting()
    {
        return logDirSetting;
    }

    /** Seconds between the heartbeats of a connection that has nothing else to send (fmpjHeartbeatInterval). */
    public int heartbeatInterval()
    {
        return heartbeatInterval;
    }

    /** Seconds of silence after which a connection that is in use is given up for lost: {@link #HEARTBEATS_BEFORE_LOSS} intervals. */
    public int heartbeatLimit()
    {
        return HEARTBEATS_BEFORE_LOSS * heartbeatInterval;
    }

    /** Seconds that a connection, a handshake or an order may take before it is given up (fmpjDaemonTimeout). */
    public int daemonTimeout()
    {
        return daemonTimeout;
    }

    /** Seconds that a daemon started by the ssh bootstrap method waits for a client before it stops itself (fmpjDaemonClaimTimeout). */
    public int daemonClaimTimeout()
    {
        return daemonClaimTimeout;
    }

    /** The most nodes that a command works on at the same time (fmpjMaxParallel). */
    public int maxParallel()
    {
        return maxParallel;
    }

    /** The most connections that a daemon serves at the same time (fmpjDaemonMaxConnections). */
    public int daemonMaxConnections()
    {
        return daemonMaxConnections;
    }

    /** The address or name of the interface where a daemon listens (fmpjDaemonBind); empty means all of them. */
    public String daemonBind()
    {
        return daemonBind;
    }

    /** The file with the secret of the daemons (fmpjSecretFile); by default {@code ~/.fastmpj/secret}, and a relative path is relative to the installation. */
    public Path secretFile()
    {
        return secretFile;
    }
}
