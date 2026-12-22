package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

/**
 * The MPI programs of the suite ({@code es.udc.gac.fastmpj.it.mpi}): finding them, the runs that their manifests ask for,
 * and the rules that decide whether a run is good.
 */
public final class MpiPrograms
{
    /** Package of the programs of the suite. */
    public static final String PACKAGE = "es.udc.gac.fastmpj.it.mpi";

    private MpiPrograms()
    {}

    /** One run: a program with a number of processes and a device. */
    public static final class Case
    {
        private final Class<?> program;
        private final int np;
        private final MpiProgram.Device device;
        private final String operation;
        private final int algorithm;

        Case(Class<?> program, int np, MpiProgram.Device device)
        {
            this(program, np, device, null, 0);
        }

        /** A run that forces the algorithm of a collective (operation is null for the algorithm that the library chooses). */
        Case(Class<?> program, int np, MpiProgram.Device device, String operation, int algorithm)
        {
            this.program = program;
            this.np = np;
            this.device = device;
            this.operation = operation;
            this.algorithm = algorithm;
        }

        /**
         * What {@code conf/collectives.properties} has to say for this run: the algorithm in the four cells of the table of
         * the operation (number of processes and size of the message, each below and above its limit; two cells, the ones of the
         * number of processes, for the operations that have no size), or nothing.
         */
        public Map<String, String> configuration()
        {
            if(operation == null)
                return Map.of();

            Map<String, String> configuration = new LinkedHashMap<>();

            // Barrier and Alltoallv do not depend on the size of a message: their table only has the cells of the number of processes
            boolean bySize = !operation.equals("barrier") && !operation.equals("alltoallv");

            for(String cell : bySize ? new String[] {"11", "12", "21", "22"} : new String[] {"11", "12"})
                configuration.put(operation + cell, String.valueOf(algorithm));

            return configuration;
        }

        /** Name of the class: what {@code fmpjrun -class} takes. */
        public String program()
        {
            return program.getName();
        }

        public int np()
        {
            return np;
        }

        public MpiProgram.Device device()
        {
            return device;
        }

        public Duration timeout()
        {
            return Duration.ofSeconds(program.getAnnotation(MpiProgram.class).timeoutSeconds());
        }

        public int exitCode()
        {
            return program.getAnnotation(MpiProgram.class).exitCode();
        }

        /** Why it is known to fail, if it is. */
        public Optional<String> knownFailure()
        {
            MpiProgram manifest = program.getAnnotation(MpiProgram.class);

            if(!manifest.knownFailure().isEmpty())
                return Optional.of(manifest.knownFailure());

            for(MpiProgram.Failure failure : manifest.knownFailures())
                if(failure.device() == device)
                    return Optional.of(failure.reason());

            return Optional.empty();
        }

        @Override
        public String toString()
        {
            String name = program.getName();
            return (name.startsWith(PACKAGE + ".") ? name.substring(PACKAGE.length() + 1) : program.getSimpleName()) + " np=" + np + " " + device.id()
                    + (operation == null ? "" : " " + operation + "=" + algorithm);
        }
    }

    /** The devices of {@code fastmpj.it.devices}: a comma separated list, a mistyped name is an error and not a device that never runs. */
    public static Set<MpiProgram.Device> enabledDevices(String list)
    {
        Set<MpiProgram.Device> devices = EnumSet.noneOf(MpiProgram.Device.class);

        for(String id : list.split(","))
            if(!id.isBlank())
                devices.add(MpiProgram.Device.of(id.strip()));

        if(devices.isEmpty())
            throw new IllegalArgumentException("No device is enabled: fastmpj.it.devices is <" + list + ">");

        return devices;
    }

    /** Classes with a {@code public static void main(String[])} in the package, found in the directory of compiled classes. */
    public static List<Class<?>> programs(Path classesDir, String packageName)
    {
        Path packageDir = classesDir.resolve(packageName.replace('.', '/'));

        try(Stream<Path> files = Files.walk(packageDir))
        {
            List<Class<?>> programs = new ArrayList<>();

            for(Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator)
            {
                String className = classesDir.relativize(file).toString().replace('/', '.').replaceAll("\\.class$", "");

                if(className.contains("$"))
                    continue;

                Class<?> candidate = Class.forName(className, false, MpiPrograms.class.getClassLoader());

                if(hasMain(candidate))
                    programs.add(candidate);
            }

            programs.sort((a, b) -> a.getName().compareTo(b.getName()));
            return programs;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
        catch(ClassNotFoundException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private static boolean hasMain(Class<?> candidate)
    {
        try
        {
            Method main = candidate.getMethod("main", String[].class);
            return Modifier.isStatic(main.getModifiers()) && main.getReturnType() == void.class;
        }
        catch(NoSuchMethodException e)
        {
            return false;
        }
    }

    /** The programs that have no manifest: the build fails if there is one, since nothing would run it. */
    public static List<Class<?>> withoutManifest(Collection<Class<?>> programs)
    {
        return programs.stream().filter(p -> p.getAnnotation(MpiProgram.class) == null).collect(Collectors.toList());
    }

    /** The runs that the manifests ask for, with the devices that are enabled (a program without a manifest has none: {@link #withoutManifest} reports it). */
    public static List<Case> cases(Collection<Class<?>> programs, Set<MpiProgram.Device> enabled)
    {
        List<Case> cases = new ArrayList<>();

        for(Class<?> program : programs)
        {
            MpiProgram manifest = program.getAnnotation(MpiProgram.class);

            if(manifest == null)
                continue;

            for(int np : manifest.np())
                for(MpiProgram.Device device : manifest.devices())
                    if(enabled.contains(device))
                        cases.add(new Case(program, np, device));

            for(MpiProgram.Algorithms sweep : manifest.algorithms())
                for(int algorithm : sweep.values())
                    for(int np : sweep.np())
                        for(MpiProgram.Device device : sweep.devices())
                            if(enabled.contains(device))
                                cases.add(new Case(program, np, device, sweep.operation(), algorithm));
        }

        return cases;
    }

    /** The devices that some program lists and that are not enabled: they do not run, and the report says so. */
    public static Set<MpiProgram.Device> notEnabled(Collection<Class<?>> programs, Set<MpiProgram.Device> enabled)
    {
        Set<MpiProgram.Device> notEnabled = EnumSet.noneOf(MpiProgram.Device.class);

        for(Class<?> program : programs)
            if(program.getAnnotation(MpiProgram.class) != null)
            {
                notEnabled.addAll(Arrays.asList(program.getAnnotation(MpiProgram.class).devices()));

                for(MpiProgram.Algorithms sweep : program.getAnnotation(MpiProgram.class).algorithms())
                    notEnabled.addAll(Arrays.asList(sweep.devices()));
            }

        notEnabled.removeAll(enabled);
        return notEnabled;
    }

    /** The native libraries that mpidev needs, besides the Java code of the distribution (which does not ship them). */
    public static final List<String> MPIDEV_LIBRARIES = List.of("libmpidev.so", "libmpi_spawner.so");
    /** The libraries that ibvdev needs in {@code lib}: the device, the library that Java loads ({@code libibvx.so}) and the one that the device is linked to. */
    public static final List<String> IBVDEV_LIBRARIES = List.of("libibvdev.so", "libibvx.so", "libibvx.so.1");
    /** The file of the settings of IBVX, which an installation of the native code puts in {@code etc}, next to {@code lib}. */
    public static final String IBVX_CONFIGURATION = "ibvx.conf";

    /**
     * The command that runs a case, as the executable (a path, or a name that the PATH resolves) followed by its arguments.
     * mpidev runs under an external launcher: {@code mpirun} starts one {@code fmpjrun-ext} for each rank, and there are no
     * daemons or ports. The coverage agent is not given to those runs.
     */
    public static List<String> commandLine(Case c, Path home, Path classes, List<String> jvmArguments, int port)
    {
        List<String> line = new ArrayList<>();

        if(c.device() == MpiProgram.Device.MPIDEV)
        {
            line.addAll(List.of("mpirun", "--oversubscribe", "-np", String.valueOf(c.np()), home.resolve("bin").resolve("fmpjrun-ext").toString(), "-spawner", "mpi",
                    "-dev", c.device().id(), "-cp", classes.toString(), "-class", c.program()));
            return line;
        }

        line.add(home.resolve("bin").resolve("fmpjrun").toString());
        line.addAll(jvmArguments);
        line.addAll(List.of("-np", String.valueOf(c.np()), "-dev", c.device().id(), "-dport", String.valueOf(port), "-cp", classes.toString(), "-class", c.program()));
        return line;
    }

    /**
     * What the enabled devices need that this machine may not have, one message for each thing that is missing: an enabled device
     * that cannot run is an error and not a device that is silently left out.
     *
     * @param nativeDir       the value of {@code fastmpj.it.native.dir} (null if it is not set)
     * @param mpirunAvailable whether {@code mpirun} is in the PATH
     */
    public static List<String> requirements(Set<MpiProgram.Device> enabled, String nativeDir, boolean mpirunAvailable)
    {
        List<String> problems = new ArrayList<>();
        boolean noDirectory = nativeDir == null || nativeDir.isBlank();

        if(enabled.contains(MpiProgram.Device.MPIDEV))
        {
            if(!mpirunAvailable)
                problems.add("mpidev needs mpirun in the PATH (an MPI implementation, for example Open MPI)");

            if(noDirectory)
                problems.add("mpidev needs fastmpj.it.native.dir: the directory with " + String.join(" and ", MPIDEV_LIBRARIES)
                        + " (build them with cmake -S native -DFMPJ_DEVICES=\"mpi;mpi_spawner\")");
            else
                for(String library : MPIDEV_LIBRARIES)
                    if(!Files.isRegularFile(Path.of(nativeDir, library)))
                        problems.add("mpidev needs " + library + ", which is not in fastmpj.it.native.dir (" + nativeDir + ")");
        }

        if(enabled.contains(MpiProgram.Device.IBVDEV))
        {
            if(noDirectory)
                problems.add("ibvdev needs fastmpj.it.native.dir: the directory with " + String.join(", ", IBVDEV_LIBRARIES) + " and, next to it, etc/" + IBVX_CONFIGURATION
                        + " (the lib and etc of an installation of cmake -S native -DFMPJ_DEVICES=\"ibv\")");
            else
            {
                for(String library : IBVDEV_LIBRARIES)
                    if(!Files.isRegularFile(Path.of(nativeDir, library)))
                        problems.add("ibvdev needs " + library + ", which is not in fastmpj.it.native.dir (" + nativeDir + ")");

                Path configuration = ibvxConfiguration(nativeDir);

                if(!Files.isRegularFile(configuration))
                    problems.add("ibvdev needs " + IBVX_CONFIGURATION + ", which is not in " + configuration.getParent() + " (the etc next to fastmpj.it.native.dir)");
            }
        }

        return problems;
    }

    /** Where an installation of the native code puts the settings of IBVX: the {@code etc} that is next to the {@code lib} of {@code fastmpj.it.native.dir}. */
    public static Path ibvxConfiguration(String nativeDir)
    {
        Path lib = Path.of(nativeDir).toAbsolutePath().normalize();

        return lib.resolveSibling("etc").resolve(IBVX_CONFIGURATION);
    }

    /** Whether an executable is in one of the directories of the PATH. */
    public static boolean onPath(String executable)
    {
        String path = System.getenv("PATH");

        if(path == null)
            return false;

        for(String directory : path.split(java.io.File.pathSeparator))
            if(!directory.isEmpty() && Files.isExecutable(Path.of(directory, executable)))
                return true;

        return false;
    }

    /**
     * The verdict of the run of a case: it fails if the run is not good; for a program that is marked with a
     * {@code knownFailure} it is skipped with the reason while the run is not good, and fails when it is good, so that
     * the mark is removed (the same rule as {@code @KnownFailure}).
     */
    public static void assertGood(Case c, Result result)
    {
        Optional<String> problem = problem(c.program(), c.exitCode(), result);

        if(!c.knownFailure().isPresent())
        {
            if(problem.isPresent())
                throw new AssertionFailedError(c + ": " + problem.get());

            return;
        }

        if(!problem.isPresent())
            throw new AssertionFailedError("The program passes now: remove knownFailure (\"" + c.knownFailure().get() + "\") from its @MpiProgram");

        // What really failed, so that a program that breaks for another reason than the known one is noticed in the report
        String cause = result.output().lines().filter(line -> line.contains("Exception") || line.contains("CheckFailed")).findFirst().orElse("no exception in the output");

        throw new TestAbortedException("Known failure (" + c.knownFailure().get() + "): " + problem.get().lines().findFirst().orElse("") + "; " + cause.strip());
    }

    /**
     * Why a run is not good, or empty if it is: it ended with the exit code that the program declares and, if that is
     * 0, it printed {@code PASSED <program>} (once); a program that ends with another code must not have printed it.
     * A run that ends with 0 without that line left before the end, and that must not look like a success.
     */
    public static Optional<String> problem(String program, int expectedExit, Result result)
    {
        String passed = "PASSED " + program;
        long passedLines = result.output().lines().filter(line -> line.stripTrailing().equals(passed)).count();
        String problem = null;

        if(result.timedOut())
            problem = "the job did not end in " + result.elapsed().toSeconds() + " s and was killed";
        else if(result.exitCode() != expectedExit)
            problem = "the job ended with exit code " + result.exitCode() + " instead of " + expectedExit;
        else if(expectedExit == 0 && passedLines == 0)
            problem = "the job ended with exit code 0 but did not print <" + passed + ">: the program left before its end";
        else if(expectedExit == 0 && passedLines > 1)
            problem = "<" + passed + "> was printed " + passedLines + " times";
        else if(expectedExit != 0 && passedLines > 0)
            problem = "<" + passed + "> was printed although the job had to end with exit code " + expectedExit;

        return Optional.ofNullable(problem).map(p -> p + "\n" + withoutBanner(result.output()));
    }

    /** The runtime starts its output with a banner of lines that begin with {@code #}: it says nothing about why a program failed. */
    private static String withoutBanner(String output)
    {
        return output.lines().dropWhile(line -> line.startsWith("#")).collect(Collectors.joining("\n"));
    }
}
