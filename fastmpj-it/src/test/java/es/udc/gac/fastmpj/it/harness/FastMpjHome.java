package es.udc.gac.fastmpj.it.harness;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A copy of the extracted distribution in which the tests run the commands of {@code bin/}.
 * The commands write into it (the logs), so every test class gets a copy of its own.
 * {@link #close()} kills every process that was started from it, whatever a test did.
 */
public final class FastMpjHome implements AutoCloseable
{
    /** The native library of jhwloc, which the CPU binding needs. */
    public static final String JHWLOC_LIBRARY = "libjhwloc.so";

    private final Path home;
    private final Path scratch;
    /* conf/collectives.properties as the distribution has it, read before the first change */
    private List<String> originalCollectives;
    private int commands = 0;

    private FastMpjHome(Path home, Path scratch)
    {
        this.home = home;
        this.scratch = scratch;
    }

    /** Copies the distribution under test into {@code parent/fastmpj}. */
    public static FastMpjHome extract(Path parent)
    {
        return extract(parent, "fastmpj");
    }

    /** Copies the distribution under test into {@code parent/name}; the name can have spaces or quotes. */
    public static FastMpjHome extract(Path parent, String name)
    {
        String source = System.getProperty("fastmpj.it.dist");

        if(source == null || !Files.isDirectory(Path.of(source)))
            throw new IllegalStateException("The distribution to test was not found (fastmpj.it.dist=" + source + "). "
                    + "The integration tests need 'mvn verify': the distribution is extracted before they run");

        Path from = Path.of(source);
        Path to = parent.resolve(name);

        try(Stream<Path> files = Files.walk(from))
        {
            for(Path file : (Iterable<Path>) files::iterator)
            {
                Path target = to.resolve(from.relativize(file).toString());

                if(Files.isDirectory(file))
                    Files.createDirectories(target);
                else
                    // The attributes keep the permission bits that make the scripts executable
                    Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
            }

            Path scratch = Files.createDirectories(parent.resolve(name + "-scratch"));
            FastMpjHome copy = new FastMpjHome(to, scratch);

            // The secret of the daemons belongs to the copy, so that no test touches (or depends on) ~/.fastmpj of whoever runs it
            copy.setProperty("fmpjSecretFile", copy.secretFile().toString());
            Secrets.create(copy.secretFile());
            copy.installNativeLibraries();
            Coverage.daemonJvmOptions(System.getProperty("fastmpj.it.agent")).ifPresent(options -> copy.setProperty("fmpjDaemonJvmOpts", options));
            return copy;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    public Path path()
    {
        return home;
    }

    /**
     * The distribution has no native code, so the libraries of mpidev, those of ibvdev with the settings of IBVX, and the one of jhwloc come from
     * {@code fastmpj.it.native.dir}, if it is set. The ones that are not in it are not installed: what needs them reports that they are missing.
     */
    private void installNativeLibraries() throws IOException
    {
        String directory = System.getProperty("fastmpj.it.native.dir");

        if(directory == null || directory.isBlank())
            return;

        List<String> libraries = new ArrayList<>(MpiPrograms.MPIDEV_LIBRARIES);
        libraries.addAll(MpiPrograms.IBVDEV_LIBRARIES);
        libraries.add(JHWLOC_LIBRARY);

        for(String library : libraries)
        {
            if(Files.exists(Path.of(directory, library)))
                Files.copy(Path.of(directory, library), home.resolve("lib").resolve(library), StandardCopyOption.REPLACE_EXISTING);
        }

        // Without it IBVX starts with settings that the device refuses (a completion queue of no entries)
        Path configuration = MpiPrograms.ibvxConfiguration(directory);

        if(Files.exists(configuration))
        {
            Files.createDirectories(home.resolve("etc"));
            Files.copy(configuration, home.resolve("etc").resolve(MpiPrograms.IBVX_CONFIGURATION), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Sets a property of {@code conf/runtime.properties} of this copy. */
    public FastMpjHome setProperty(String key, String value)
    {
        Path file = home.resolve("conf").resolve("runtime.properties");

        try
        {
            List<String> lines = new ArrayList<>(Files.readAllLines(file));
            boolean replaced = false;

            for(int i = 0; i < lines.size(); i++)
            {
                if(lines.get(i).startsWith(key + "="))
                {
                    lines.set(i, key + "=" + value);
                    replaced = true;
                }
            }

            if(!replaced)
                lines.add(key + "=" + value);

            Files.write(file, lines);
            return this;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Sets what {@code conf/collectives.properties} of this copy says: the file of the distribution with these keys changed
     * (none: as the distribution has it). The ranks read it when they start, so it applies to the next run.
     */
    public FastMpjHome setCollectives(Map<String, String> overrides)
    {
        Path file = home.resolve("conf").resolve("collectives.properties");

        try
        {
            if(originalCollectives == null)
                originalCollectives = Files.readAllLines(file);

            List<String> lines = new ArrayList<>(originalCollectives);

            for(Map.Entry<String, String> entry : overrides.entrySet())
            {
                boolean replaced = false;

                for(int i = 0; i < lines.size(); i++)
                    if(lines.get(i).startsWith(entry.getKey() + "="))
                    {
                        lines.set(i, entry.getKey() + "=" + entry.getValue());
                        replaced = true;
                    }

                if(!replaced)
                    lines.add(entry.getKey() + "=" + entry.getValue());
            }

            Files.write(file, lines);
            return this;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /** The file with the secret that the daemons and the commands of this copy share; it exists from the start. */
    public Path secretFile()
    {
        return scratch.resolve("secret");
    }

    /** The directory where this copy keeps its logs by default. */
    public Path logsDir()
    {
        return home.resolve("logs");
    }

    /** A directory of its own for the files of a test, next to the copy. */
    public Path scratchDir()
    {
        return scratch;
    }

    /** The names of the files of a directory, sorted; empty if it does not exist. */
    public static List<String> files(Path directory)
    {
        if(!Files.isDirectory(directory))
            return List.of();

        try(Stream<Path> list = Files.list(directory))
        {
            return list.map(file -> file.getFileName().toString()).filter(name -> !name.equals(".gitkeep")).sorted().collect(Collectors.toList());
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes a hostfile with one machine per line. */
    public Path writeHostfile(String... hosts)
    {
        try
        {
            return Files.write(scratch.resolve("hostfile-" + (commands++)), List.of(hosts));
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    /** Starts a command of {@code bin/}, working in the scratch directory. */
    public Running start(String command, String... args)
    {
        return startIn(scratch, command, args);
    }

    /** Starts a command of {@code bin/} in a working directory. */
    public Running startIn(Path workDir, String command, String... args)
    {
        return startIn(workDir, Map.of(), command, args);
    }

    /**
     * Starts a command of {@code bin/} with changes to its environment: a value sets the variable and an
     * empty value removes it. FMPJ_HOME is that of this copy unless the changes say otherwise.
     */
    public Running startIn(Path workDir, Map<String, String> env, String command, String... args)
    {
        return startWithInput(workDir, env, null, command, args);
    }

    /** As {@link #startIn(Path, Map, String, String...)}, with the text as the standard input of the command, which is then closed. */
    public Running startWithInput(Path workDir, Map<String, String> env, String input, String command, String... args)
    {
        List<String> line = new ArrayList<>();
        line.add(home.resolve("bin").resolve(command).toString());
        line.addAll(List.of(args));

        return launch(workDir, env, input, line, command);
    }

    /**
     * Starts {@code java} directly, without the scripts of {@code bin/}, with the jars of this copy in the class
     * path. The scripts deduce and export FMPJ_HOME, so this is the way to run the Java runtime without it.
     */
    public Running startJava(Path workDir, Map<String, String> env, String... args)
    {
        String javaHome = System.getProperty("fastmpj.it.java.home", "");
        Path java = Path.of(javaHome.isBlank() ? System.getProperty("java.home") : javaHome, "bin", "java");
        Path lib = home.resolve("lib");

        List<String> line = new ArrayList<>(List.of(java.toString(), "-cp", lib.resolve("mpj.jar") + File.pathSeparator + lib.resolve("runtime.jar"),
                "-Djava.library.path=" + lib));
        line.addAll(List.of(args));

        return launch(workDir, env, null, line, "java");
    }

    private Running launch(Path workDir, Map<String, String> changes, String input, List<String> line, String label)
    {
        ProcessBuilder builder = new ProcessBuilder(line).directory(workDir.toFile()).redirectErrorStream(true);
        Map<String, String> env = builder.environment();
        env.put("FMPJ_HOME", home.toString());
        env.remove("JAVA_HOME");

        String javaHome = System.getProperty("fastmpj.it.java.home", "");

        if(!javaHome.isBlank())
            env.put("JAVA_HOME", javaHome);

        changes.forEach((name, value) ->
        {
            if(value.isEmpty())
                env.remove(name);
            else
                env.put(name, value);
        });

        try
        {
            Path output = scratch.resolve("output-" + (commands++) + "-" + label + ".txt");
            builder.redirectOutput(output.toFile());
            Process process = builder.start();

            if(input != null)
            {
                try(OutputStream stdin = process.getOutputStream())
                {
                    stdin.write(input.getBytes(StandardCharsets.UTF_8));
                }
            }

            return new Running(process, output);
        }
        catch(IOException e)
        {
            throw new UncheckedIOException("cannot start " + line, e);
        }
    }

    /** Runs a command of {@code bin/} and waits for it; if it takes longer than the timeout it is killed. */
    public Result run(Duration timeout, String command, String... args)
    {
        return start(command, args).await(timeout);
    }

    /** Runs a command line that is not a command of {@code bin/} (the executable is its first element) and waits for it. */
    public Result runLine(Path workDir, Duration timeout, List<String> line)
    {
        return launch(workDir, Map.of(), null, line, Path.of(line.get(0)).getFileName().toString()).await(timeout);
    }

    /** As {@link #run}, in a working directory. */
    public Result runIn(Path workDir, Duration timeout, String command, String... args)
    {
        return startIn(workDir, command, args).await(timeout);
    }

    /** The processes started from this copy whose command line contains the text (all of them if it is empty). */
    public List<ProcessHandle> processes(String text)
    {
        String marker = home.toString();

        return ProcessHandle.allProcesses()
                .filter(ProcessHandle::isAlive)
                .filter(p -> p.info().commandLine().map(c -> c.contains(marker) && c.contains(text)).orElse(false))
                .collect(Collectors.toList());
    }

    /** The daemons ({@code fmpjd}). */
    public List<ProcessHandle> daemons()
    {
        return processes("es.udc.gac.fastmpj.runtime.FMPJ daemon");
    }

    /** The JVMs of {@code fmpjrun} and {@code fmpjexec}, which wait for the output of the job. */
    public List<ProcessHandle> clients()
    {
        List<ProcessHandle> clients = processes("es.udc.gac.fastmpj.runtime.FMPJ exec");
        clients.addAll(processes("es.udc.gac.fastmpj.runtime.FMPJ run"));
        return clients;
    }

    /** The JVMs of the ranks (with niodev one per rank, with smdev one for all of them). */
    public List<ProcessHandle> ranks()
    {
        return processes("-Dmpj.rank=");
    }

    /** Kills every process that was started from this copy (daemons, clients and ranks). */
    public void killAll()
    {
        List<ProcessHandle> found = processes("");
        found.forEach(ProcessHandle::destroyForcibly);

        Wait.until(Duration.ofSeconds(5), () -> processes("").isEmpty());
    }

    @Override
    public void close()
    {
        killAll();
    }
}
