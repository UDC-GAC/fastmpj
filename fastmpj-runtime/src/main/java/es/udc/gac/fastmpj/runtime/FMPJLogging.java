package es.udc.gac.fastmpj.runtime;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.lang.System.Logger.Level;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.ResourceBundle;
import java.util.function.Supplier;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * The log of the runtime. The classes get their logger with {@link #getLogger(Class)}, which is a
 * {@link System.Logger}, so a log can be redirected to SLF4J or Log4j with the bridges of those projects.
 * <p>
 * The level comes from {@code fmpjLogLevel} ({@link FMPJConfig#logLevel()}). While it is off the logger does
 * nothing, and no file is created: it is created when the first record is written, in the directory that
 * {@link #chooseDirectory} picks. By default, the backend of {@link System.Logger} is
 * {@code java.util.logging}, configured here; with another backend that configuration has no effect.
 * <p>
 * A failure of the log never makes a command fail: it is reported once on the standard error and the log is
 * disabled.
 */
public final class FMPJLogging
{
    static final String ROOT_NAME = "es.udc.gac.fastmpj";

    private static final System.Logger NOP = new NopLogger();

    private FMPJLogging()
    {
    }

    /**
     * The arguments of a command as they can be written to the log: the value of every {@code -env name=value} is
     * replaced by {@code ***}, because the environment variables of a job may be secrets.
     */
    static List<String> hideEnvironmentValues(String[] arguments)
    {
        List<String> shown = new ArrayList<>();

        for(int i = 0; i < arguments.length; i++)
        {
            String argument = arguments[i];
            shown.add(argument);

            if((argument.equals("-env") || argument.equals("--env")) && i + 1 < arguments.length)
                shown.add(hideValue(arguments[++i]));
            else if(argument.startsWith("--env="))
                shown.set(shown.size() - 1, "--env=" + hideValue(argument.substring("--env=".length())));
        }

        return shown;
    }

    private static String hideValue(String variable)
    {
        int equals = variable.indexOf('=');
        return equals < 0 ? variable : variable.substring(0, equals + 1) + "***";
    }

    /** The loggers of FastMPJ: the classes of the runtime and of the devices are below the first name, those of the MPI API are below the second. */
    private static final String[] NAMESPACES = {ROOT_NAME, "mpi"};

    // java.util.logging keeps loggers weakly: a reference is needed so that their configuration is not lost
    private static final List<Logger> CONFIGURED = new ArrayList<>();
    private static boolean configured;

    /**
     * Configures, once per JVM, the loggers of FastMPJ in java.util.logging: the level, and the file that every
     * record goes to. It is called by the first class that logs (and by {@link RankLogConfig} in the JVM of a rank), and
     * a call that comes from inside the first one, because creating a logger starts java.util.logging, does nothing.
     * With the log off the loggers are only given the level OFF, which is what keeps the core quiet in a rank.
     */
    static synchronized void configureLoggers()
    {
        if(configured)
            return;

        configured = true;

        Level level = level();
        Handler handler = level == Level.OFF ? null : new FileLogHandler();

        for(String name : NAMESPACES)
        {
            Logger logger = Logger.getLogger(name);

            logger.setUseParentHandlers(false);
            logger.setLevel(toJul(level));

            if(handler != null)
                logger.addHandler(handler);

            CONFIGURED.add(logger);
        }
    }

    /**
     * The logger of a class of the runtime, which is a no-op logger while the log is off.
     *
     * @param owner the class that logs
     */
    public static System.Logger getLogger(Class<?> owner)
    {
        if(level() == Level.OFF)
            return NOP;

        configureLoggers();
        return System.getLogger(owner.getName());
    }

    /** An unusable configuration is reported by the command, so for the log it means that nothing is logged. */
    private static Level level()
    {
        try
        {
            return FMPJConfig.get().logLevel();
        }
        catch(FMPJRuntimeException e)
        {
            return Level.OFF;
        }
    }

    static java.util.logging.Level toJul(Level level)
    {
        switch(level)
        {
            case ERROR: return java.util.logging.Level.SEVERE;
            case WARNING: return java.util.logging.Level.WARNING;
            case INFO: return java.util.logging.Level.INFO;
            case DEBUG: return java.util.logging.Level.FINE;
            case TRACE: return java.util.logging.Level.FINER;
            case ALL: return java.util.logging.Level.ALL;
            default: return java.util.logging.Level.OFF;
        }
    }

    static String toName(java.util.logging.Level level)
    {
        int value = level.intValue();

        if(value >= java.util.logging.Level.SEVERE.intValue())
            return "ERROR";
        else if(value >= java.util.logging.Level.WARNING.intValue())
            return "WARN";
        else if(value >= java.util.logging.Level.INFO.intValue())
            return "INFO";
        else if(value >= java.util.logging.Level.FINE.intValue())
            return "DEBUG";
        else
            return "TRACE";
    }

    /** Where the log goes and, if it is not where it was asked for or expected, what to tell the user about it. */
    static final class Destination
    {
        final Path directory;
        final String notice;

        Destination(Path directory, String notice)
        {
            this.directory = directory;
            this.notice = notice;
        }
    }

    /**
     * The directory of the log: the one that the user asked for (the {@code fmpj.log.dir} property, then
     * {@code fmpjLogDir}); else the logs directory of the installation; else {@code fastmpj-<user>} in the
     * temporary directory. A directory that cannot be written is skipped, and that is told in the notice.
     *
     * @param property the value of the fmpj.log.dir system property, or null
     * @param setting  the value of fmpjLogDir, empty if it was not given
     * @return null if no directory can be used
     */
    static Destination chooseDirectory(String property, String setting, String homeLogs, String temporary, String user)
    {
        String asked = property != null && !property.isBlank() ? property : setting;
        String notice = null;

        if(asked != null && !asked.isBlank())
        {
            String problem = prepare(Path.of(asked), false);

            if(problem == null)
                return new Destination(Path.of(asked), null);

            notice = "The log directory " + asked + " cannot be used (" + problem + ")";
        }

        String problem = prepare(Path.of(homeLogs), false);

        if(problem == null)
            return new Destination(Path.of(homeLogs), notice);

        Path fallback = Path.of(temporary, "fastmpj-" + fileNameSafe(user));
        String why = prepare(fallback, true);

        if(why != null)
            return null;

        return new Destination(fallback, (notice == null ? "" : notice + ". ") + "The log directory " + homeLogs + " cannot be used ("
                + problem + "): the log is written to " + fallback);
    }

    /** Creates the directory if needed; returns why it cannot be written, or null if it can. */
    private static String prepare(Path directory, boolean ownerOnly)
    {
        try
        {
            if(!Files.isDirectory(directory))
            {
                if(ownerOnly && supportsPosix(directory.getParent()))
                    Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
                else
                    Files.createDirectories(directory);
            }

            return Files.isWritable(directory) ? null : "it is not writable";
        }
        catch(IOException | SecurityException e)
        {
            return String.valueOf(e);
        }
    }

    private static boolean supportsPosix(Path path)
    {
        try
        {
            return path != null && Files.getFileStore(path).supportsFileAttributeView("posix");
        }
        catch(IOException e)
        {
            return false;
        }
    }

    static String fileNameSafe(String text)
    {
        return text.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** {@code runtime_<user>_<host>_<yyyy-MM-dd_HH-mm-ss-SSS>_<pid>.log}; it sorts by date and the pid tells the processes apart. */
    static String fileName(String user, String host, LocalDateTime when, long pid)
    {
        return "runtime_" + fileNameSafe(user) + "_" + fileNameSafe(host) + "_"
                + when.format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS")) + "_" + pid + ".log";
    }

    /** One line per record: date, level, thread, logger and message, followed by the stack trace if there is one. */
    static final class LineFormatter extends Formatter
    {
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
        private static final String PREFIX = ROOT_NAME + ".";

        @Override
        public String format(LogRecord record)
        {
            String logger = record.getLoggerName() == null ? "" : record.getLoggerName();

            if(logger.startsWith(PREFIX))
                logger = logger.substring(PREFIX.length());

            StringBuilder line = new StringBuilder()
                    .append(LocalDateTime.ofInstant(record.getInstant(), ZoneId.systemDefault()).format(TIME))
                    .append(' ').append(String.format("%-5s", toName(record.getLevel())))
                    .append(" [").append(Thread.currentThread().getName()).append("] ")
                    .append(logger).append(" - ").append(formatMessage(record)).append(System.lineSeparator());

            if(record.getThrown() != null)
            {
                StringWriter trace = new StringWriter();
                record.getThrown().printStackTrace(new PrintWriter(trace));
                line.append(trace);
            }

            return line.toString();
        }
    }

    /**
     * Writes the records to a file that is created with the first one, with permissions for its owner
     * only, and flushes after each, so that nothing is lost if the process is killed. The file starts with
     * a few lines that identify the process and its environment.
     */
    static final class FileLogHandler extends Handler
    {
        private final Destination forced;
        private Writer writer;
        private boolean failed;

        FileLogHandler()
        {
            this(null);
        }

        /** @param forced a destination to use instead of choosing it from the configuration (for the tests) */
        FileLogHandler(Destination forced)
        {
            this.forced = forced;
            setFormatter(new LineFormatter());
        }

        @Override
        public synchronized void publish(LogRecord record)
        {
            if(failed || !isLoggable(record))
                return;

            try
            {
                if(writer == null)
                    open();

                writer.write(getFormatter().format(record));
                writer.flush();
            }
            catch(IOException | RuntimeException e)
            {
                failed = true;
                System.err.println("FastMPJ: the log cannot be written and has been disabled: " + e);
            }
        }

        private void open() throws IOException
        {
            Destination destination = forced != null ? forced : destinationFromConfiguration();

            if(destination == null)
                throw new IOException("there is no directory where it can be written");

            if(destination.notice != null)
                System.err.println("FastMPJ: " + destination.notice);

            Path file = destination.directory.resolve(fileName(System.getProperty("user.name", "unknown"), hostName(), LocalDateTime.now(),
                    ProcessHandle.current().pid()));

            if(supportsPosix(destination.directory))
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));

            writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            writer.write(header());
            writer.flush();
        }

        private static Destination destinationFromConfiguration()
        {
            FMPJConfig config = FMPJConfig.get();

            return chooseDirectory(System.getProperty(FMPJConfig.LOG_DIR_PROPERTY), config.logDirSetting(), config.homeLogDir(),
                    System.getProperty("java.io.tmpdir"), System.getProperty("user.name", "unknown"));
        }

        private static String hostName()
        {
            try
            {
                return InetAddress.getLocalHost().getHostName();
            }
            catch(IOException e)
            {
                return "unknown-host";
            }
        }

        private String header()
        {
            StringBuilder text = new StringBuilder();
            String eol = System.lineSeparator();
            ProcessHandle.Info info = ProcessHandle.current().info();
            // The arguments are taken one by one, and not as the command line, to be able to hide what is secret in them
            String command = info.command().map(name -> name + info.arguments().map(arguments -> " " + String.join(" ", hideEnvironmentValues(arguments))).orElse(""))
                    .orElse("unknown");

            text.append("# FastMPJ ").append(FMPJRuntimeUtil.version()).append(" log of process ").append(ProcessHandle.current().pid())
                    .append(" on ").append(hostName()).append(", user ").append(System.getProperty("user.name")).append(eol);
            text.append("# Command: ").append(command).append(eol);
            text.append("# JVM: ").append(System.getProperty("java.vm.name")).append(' ').append(System.getProperty("java.version"))
                    .append(" (").append(System.getProperty("java.vm.vendor")).append(") on ").append(System.getProperty("os.name")).append(' ')
                    .append(System.getProperty("os.version")).append(eol);

            if(forced == null)
            {
                FMPJConfig config = FMPJConfig.get();
                text.append("# FMPJ_HOME=").append(config.fmpjHome()).append(", JAVA_HOME=").append(config.javaHome()).append(", IBVX_HOME=")
                        .append(config.ibvxHome()).append(eol);
                text.append("# Log level: ").append(config.logLevel()).append(", daemon JVM options: ").append(config.daemonJvmOpts()).append(eol);
            }

            return text.toString();
        }

        @Override
        public synchronized void flush()
        {
            try
            {
                if(writer != null)
                    writer.flush();
            }
            catch(IOException e)
            {
                // Nothing can be done about it
            }
        }

        @Override
        public synchronized void close()
        {
            try
            {
                if(writer != null)
                    writer.close();
            }
            catch(IOException e)
            {
                // Nothing can be done about it
            }

            writer = null;
            failed = true;
        }
    }

    /** The logger of a log that is off. */
    private static final class NopLogger implements System.Logger
    {
        @Override
        public String getName()
        {
            return ROOT_NAME;
        }

        @Override
        public boolean isLoggable(Level level)
        {
            return false;
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String msg, Throwable thrown)
        {
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String format, Object... params)
        {
        }

        @Override
        public void log(Level level, Supplier<String> msgSupplier)
        {
        }

        @Override
        public void log(Level level, Supplier<String> msgSupplier, Throwable thrown)
        {
        }
    }
}
