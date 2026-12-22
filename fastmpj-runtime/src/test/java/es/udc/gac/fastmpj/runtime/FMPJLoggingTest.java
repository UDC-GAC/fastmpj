package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.util.List;
import java.util.logging.LogRecord;

import es.udc.gac.fastmpj.runtime.FMPJLogging.Destination;
import es.udc.gac.fastmpj.runtime.FMPJLogging.FileLogHandler;
import es.udc.gac.fastmpj.runtime.FMPJLogging.LineFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FMPJLoggingTest
{
    private static final String USER = "alice";

    @TempDir
    Path tmp;

    private final PrintStream originalErr = System.err;

    @AfterEach
    void restoreTheStandardError() throws IOException
    {
        System.setErr(originalErr);

        // A test that makes a directory read-only must not stop the temporary directory from being deleted
        try(var directories = Files.list(tmp))
        {
            for(Path directory : (Iterable<Path>) directories::iterator)
                directory.toFile().setWritable(true);
        }
    }

    private Path directory(String name) throws IOException
    {
        return Files.createDirectories(tmp.resolve(name));
    }

    private static boolean posix(Path path) throws IOException
    {
        return Files.getFileStore(path).supportsFileAttributeView("posix");
    }

    private Path readOnlyDirectory(String name) throws IOException
    {
        Path directory = directory(name);
        assumeTrue(posix(directory));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-xr-xr-x"));
        assumeTrue(!Files.isWritable(directory), "the directory is writable (running as root?)");
        return directory;
    }

    @Test
    void theLogIsOffWhenThereIsNoUsableConfiguration()
    {
        // In the tests there is no installation, so the configuration fails and the log must do nothing instead of failing
        System.Logger logger = FMPJLogging.getLogger(FMPJLoggingTest.class);

        for(Level level : Level.values())
            assertFalse(logger.isLoggable(level), level.toString());

        logger.log(Level.ERROR, () -> {
            throw new AssertionError("a message of a log that is off must not be built");
        });
    }

    @Test
    void theDirectoryThatTheUserAskedForWinsOverEverything() throws IOException
    {
        Path asked = tmp.resolve("asked");
        Path fromSetting = tmp.resolve("setting");

        Destination byProperty = FMPJLogging.chooseDirectory(asked.toString(), fromSetting.toString(), directory("home-logs").toString(),
                tmp.resolve("temporary").toString(), USER);
        Destination bySetting = FMPJLogging.chooseDirectory(null, fromSetting.toString(), directory("home-logs").toString(),
                tmp.resolve("temporary").toString(), USER);

        assertEquals(asked, byProperty.directory);
        assertNull(byProperty.notice);
        assertTrue(Files.isDirectory(asked), "the directory is created");
        assertEquals(fromSetting, bySetting.directory);
        assertNull(bySetting.notice);
    }

    @Test
    void withoutARequestTheLogsDirectoryOfTheInstallationIsUsed() throws IOException
    {
        Path homeLogs = directory("home-logs");

        for(String blank : new String[] {null, "", "  "})
        {
            Destination destination = FMPJLogging.chooseDirectory(blank, blank, homeLogs.toString(), tmp.resolve("temporary").toString(), USER);

            assertEquals(homeLogs, destination.directory);
            assertNull(destination.notice);
        }
    }

    @Test
    void theLogsDirectoryOfTheInstallationIsCreatedIfItDoesNotExist()
    {
        Path homeLogs = tmp.resolve("home").resolve("logs");

        Destination destination = FMPJLogging.chooseDirectory(null, "", homeLogs.toString(), tmp.resolve("temporary").toString(), USER);

        assertEquals(homeLogs, destination.directory);
        assertTrue(Files.isDirectory(homeLogs));
    }

    @Test
    void aReadOnlyInstallationLogsToTheTemporaryDirectoryAndSaysSo() throws IOException
    {
        Path homeLogs = readOnlyDirectory("home-logs");
        Path temporary = directory("temporary");

        Destination destination = FMPJLogging.chooseDirectory(null, "", homeLogs.toString(), temporary.toString(), USER);

        assertEquals(temporary.resolve("fastmpj-" + USER), destination.directory);
        assertTrue(destination.notice.contains(homeLogs.toString()), destination.notice);
        assertTrue(destination.notice.contains(destination.directory.toString()), destination.notice);
        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(destination.directory));
    }

    @Test
    void aRequestedDirectoryThatCannotBeUsedIsReportedAndTheNormalOrderApplies() throws IOException
    {
        Path file = Files.writeString(tmp.resolve("a-file"), "x");
        Path homeLogs = directory("home-logs");
        Path asked = file.resolve("logs");

        Destination destination = FMPJLogging.chooseDirectory(asked.toString(), "", homeLogs.toString(), tmp.resolve("temporary").toString(), USER);

        assertEquals(homeLogs, destination.directory);
        assertTrue(destination.notice.contains(asked.toString()), destination.notice);
    }

    @Test
    void ifNoDirectoryCanBeUsedThereIsNoDestination() throws IOException
    {
        Path file = Files.writeString(tmp.resolve("a-file"), "x");

        assertNull(FMPJLogging.chooseDirectory(file.resolve("a").toString(), "", file.resolve("b").toString(), file.resolve("c").toString(), USER));
    }

    @Test
    void theUserNameIsMadeSafeForAFileName()
    {
        assertEquals("EXAMPLE_alice", FMPJLogging.fileNameSafe("EXAMPLE\\alice"));
        assertEquals("a_b_c", FMPJLogging.fileNameSafe("a b/c"));
        assertEquals("rey.exposito-1", FMPJLogging.fileNameSafe("rey.exposito-1"));
    }

    @Test
    void theFileNameHasTheUserTheHostTheDateAndThePid()
    {
        String name = FMPJLogging.fileName(USER, "node 01", LocalDateTime.of(2026, 10, 16, 9, 5, 7, 42_000_000), 1234);

        assertEquals("runtime_alice_node_01_2026-10-16_09-05-07-042_1234.log", name);
    }

    @Test
    void levelsAreMappedToJavaUtilLoggingAndBack()
    {
        assertEquals(java.util.logging.Level.SEVERE, FMPJLogging.toJul(Level.ERROR));
        assertEquals(java.util.logging.Level.WARNING, FMPJLogging.toJul(Level.WARNING));
        assertEquals(java.util.logging.Level.INFO, FMPJLogging.toJul(Level.INFO));
        assertEquals(java.util.logging.Level.FINE, FMPJLogging.toJul(Level.DEBUG));
        assertEquals(java.util.logging.Level.FINER, FMPJLogging.toJul(Level.TRACE));
        assertEquals(java.util.logging.Level.OFF, FMPJLogging.toJul(Level.OFF));

        assertEquals("ERROR", FMPJLogging.toName(java.util.logging.Level.SEVERE));
        assertEquals("WARN", FMPJLogging.toName(java.util.logging.Level.WARNING));
        assertEquals("INFO", FMPJLogging.toName(java.util.logging.Level.INFO));
        assertEquals("DEBUG", FMPJLogging.toName(java.util.logging.Level.FINE));
        assertEquals("TRACE", FMPJLogging.toName(java.util.logging.Level.FINER));
        assertEquals("TRACE", FMPJLogging.toName(java.util.logging.Level.FINEST));
    }

    @Test
    void aRecordIsOneLineWithoutThePackageOfTheLogger()
    {
        LogRecord record = new LogRecord(java.util.logging.Level.INFO, "Daemon started: port=11030");
        record.setLoggerName("es.udc.gac.fastmpj.runtime.fmpjdaemon.FMPJDaemon");

        String text = new LineFormatter().format(record);

        assertTrue(text.matches("\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} INFO  \\[.+\\] runtime\\.fmpjdaemon\\.FMPJDaemon - Daemon started: port=11030\\R"), text);
    }

    @Test
    void theLoggersOfTheDevicesKeepTheirPackageBelowFastmpjAndMpiKeepsItsName()
    {
        LogRecord device = new LogRecord(java.util.logging.Level.FINE, "Initialization: rank=0");
        device.setLoggerName("es.udc.gac.fastmpj.xxdev.niodev.NIODevice");
        LogRecord api = new LogRecord(java.util.logging.Level.WARNING, "CPU binding failed");
        api.setLoggerName("mpi.HwlocBinding");

        assertTrue(new LineFormatter().format(device).contains(" DEBUG [") && new LineFormatter().format(device).contains("] xxdev.niodev.NIODevice - Initialization"),
                new LineFormatter().format(device));
        assertTrue(new LineFormatter().format(api).contains("] mpi.HwlocBinding - CPU binding failed"), new LineFormatter().format(api));
    }

    @Test
    void theStackTraceOfAnExceptionFollowsTheRecord()
    {
        LogRecord record = new LogRecord(java.util.logging.Level.SEVERE, "Cannot start the daemon");
        record.setThrown(new IOException("Address already in use"));

        String text = new LineFormatter().format(record);

        assertTrue(text.contains(" ERROR "), text);
        assertTrue(text.contains("java.io.IOException: Address already in use"), text);
        assertTrue(text.contains("\tat "), text);
    }

    @Test
    void theFileIsCreatedWithTheFirstRecordAndOnlyItsOwnerCanReadIt() throws IOException
    {
        Path directory = directory("logs");
        FileLogHandler handler = new FileLogHandler(new Destination(directory, null));

        assertEquals(List.of(), names(directory), "nothing is written until there is a record");

        handler.publish(new LogRecord(java.util.logging.Level.INFO, "first"));
        handler.publish(new LogRecord(java.util.logging.Level.WARNING, "second"));

        List<String> names = names(directory);
        assertEquals(1, names.size(), names.toString());
        assertTrue(names.get(0).matches("runtime_.+_\\d+\\.log"), names.get(0));

        Path file = directory.resolve(names.get(0));
        List<String> lines = Files.readAllLines(file);

        // Everything is already on disk, as if the process had been killed here
        assertTrue(lines.get(0).startsWith("# FastMPJ "), lines.get(0));
        assertTrue(lines.stream().anyMatch(line -> line.contains("INFO  [") && line.endsWith(" - first")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("WARN  [") && line.endsWith(" - second")), lines.toString());

        if(posix(directory))
            assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));

        handler.close();
    }

    @Test
    void aLogThatCannotBeWrittenIsReportedOnceAndDisabled() throws IOException
    {
        Path file = Files.writeString(tmp.resolve("a-file"), "x");
        ByteArrayOutputStream error = new ByteArrayOutputStream();
        System.setErr(new PrintStream(error, true));
        FileLogHandler handler = new FileLogHandler(new Destination(file.resolve("logs"), null));

        handler.publish(new LogRecord(java.util.logging.Level.INFO, "one"));
        handler.publish(new LogRecord(java.util.logging.Level.INFO, "two"));

        String message = error.toString();
        assertNotNull(message);
        assertEquals(1, message.lines().count(), message);
        assertTrue(message.contains("the log cannot be written and has been disabled"), message);
    }

    private static List<String> names(Path directory) throws IOException
    {
        try(var files = Files.list(directory))
        {
            return files.map(file -> file.getFileName().toString()).sorted().collect(java.util.stream.Collectors.toList());
        }
    }

    @Test
    void theValuesOfTheEnvironmentOfAJobAreHiddenInTheArguments()
    {
        assertEquals(List.of("run", "-np", "2", "-env", "TOKEN=***", "--env=A=***", "-env", "NOVALUE", "-class", "App"),
                FMPJLogging.hideEnvironmentValues(new String[] {"run", "-np", "2", "-env", "TOKEN=s3cr3t=x", "--env=A=b", "-env", "NOVALUE", "-class", "App"}));
        assertEquals(List.of("-env"), FMPJLogging.hideEnvironmentValues(new String[] {"-env"}));
    }
}
