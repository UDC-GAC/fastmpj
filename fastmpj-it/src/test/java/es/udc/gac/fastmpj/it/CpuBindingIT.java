package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.TestApps;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * {@code -cpu-bind core}: the ranks run on the cores that the runtime gives them. The machine needs hwloc and the native
 * library of jhwloc, which the distribution does not ship: the tests that bind run where {@code fastmpj.it.native.dir}
 * has {@code libjhwloc.so} (see {@link FastMpjHome}), and the one without the library runs everywhere.
 */
class CpuBindingIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final Pattern AFFINITY = Pattern.compile("^affinity (\\d+) (\\S+)$", Pattern.MULTILINE);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    @AfterEach
    void killLeftovers()
    {
        fastmpj.killAll();
    }

    private static boolean hasJhwloc(FastMpjHome home)
    {
        return Files.exists(home.path().resolve("lib").resolve(FastMpjHome.JHWLOC_LIBRARY));
    }

    /** Runs the application that prints, for each rank, the CPUs that its thread may run on. */
    private static Result affinity(FastMpjHome home, String device, String... binding)
    {
        String[] options = new String[] { "-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)) };
        String[] app = new String[] { "-cp", TestApps.classes().toString(), "-class", TestApps.PROBE, "affinity" };
        String[] all = new String[options.length + binding.length + app.length];

        System.arraycopy(options, 0, all, 0, options.length);
        System.arraycopy(binding, 0, all, options.length, binding.length);
        System.arraycopy(app, 0, all, options.length + binding.length, app.length);

        return home.runIn(tmp, TIMEOUT, "fmpjrun", all);
    }

    /** The CPUs of each rank, from what the application printed: a list such as 0-1,4. */
    // Java cannot create an array of a generic type
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Set<Integer>[] cpusOfTheRanks(Result result)
    {
        Set<Integer>[] cpus = new Set[2];
        Matcher matcher = AFFINITY.matcher(result.output());

        while(matcher.find())
            cpus[Integer.parseInt(matcher.group(1))] = parse(matcher.group(2));

        assertTrue(cpus[0] != null && cpus[1] != null, "both ranks print their CPUs\n" + result);

        return cpus;
    }

    private static Set<Integer> parse(String list)
    {
        Set<Integer> cpus = new TreeSet<>();

        for(String range : list.split(","))
        {
            String[] bounds = range.split("-");
            int last = Integer.parseInt(bounds[bounds.length - 1]);

            for(int cpu = Integer.parseInt(bounds[0]); cpu <= last; cpu++)
                cpus.add(cpu);
        }

        return cpus;
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void withoutBindingTheRanksCanRunOnAnyCpu(String device)
    {
        Result result = affinity(fastmpj, device);
        Set<Integer>[] cpus = cpusOfTheRanks(result);

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(cpus[0], cpus[1], result.toString());
        assertFalse(result.contains("bound to"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void eachRankRunsOnItsOwnCore(String device) throws IOException
    {
        assumeTrue(hasJhwloc(fastmpj), "libjhwloc.so is not in fastmpj.it.native.dir");
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 4, "two cores are needed");

        Set<Integer> anywhere = cpusOfTheRanks(affinity(fastmpj, device))[0];
        Result result = affinity(fastmpj, device, "-cpu-bind", "core");
        Set<Integer>[] cpus = cpusOfTheRanks(result);

        assertEquals(0, result.exitCode(), result.toString());

        for(Set<Integer> own : cpus)
        {
            assertFalse(own.isEmpty(), result.toString());
            assertNotEquals(anywhere, own, "the rank is bound\n" + result);
            assertTrue(anywhere.containsAll(own), result.toString());
        }

        Set<Integer> shared = new HashSet<>(cpus[0]);
        shared.retainAll(cpus[1]);
        assertTrue(shared.isEmpty(), "the ranks run on different cores: " + cpus[0] + " and " + cpus[1] + "\n" + result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void theBindingCanBeDisplayed(String device)
    {
        assumeTrue(hasJhwloc(fastmpj), "libjhwloc.so is not in fastmpj.it.native.dir");
        assumeTrue(Runtime.getRuntime().availableProcessors() >= 4, "two cores are needed");

        Result result = affinity(fastmpj, device, "-cpu-bind", "core", "-display-binding");

        assertEquals(0, result.exitCode(), result.toString());
        assertTrue(result.contains("Rank 0 bound to 0x"), result.toString());
        assertTrue(result.contains("Rank 1 bound to 0x"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void theBindingCanBeDisplayedWithoutBindingTheRanks(String device)
    {
        assumeTrue(hasJhwloc(fastmpj), "libjhwloc.so is not in fastmpj.it.native.dir");

        Result result = affinity(fastmpj, device, "-display-binding");
        Set<Integer>[] cpus = cpusOfTheRanks(result);

        assertEquals(0, result.exitCode(), result.toString());
        assertEquals(cpus[0], cpus[1], result.toString());
        assertTrue(result.contains("Rank 0 bound to 0x"), result.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void withoutTheLibraryBindingByCoreIsAnErrorAndNoRankRuns(String device) throws IOException
    {
        try(FastMpjHome home = FastMpjHome.extract(tmp, "without-jhwloc-" + device))
        {
            Files.deleteIfExists(home.path().resolve("lib").resolve(FastMpjHome.JHWLOC_LIBRARY));

            Result result = affinity(home, device, "-cpu-bind", "core");

            assertNotEquals(0, result.exitCode(), result.toString());
            assertTrue(result.contains("-cpu-bind core was requested but the hwloc topology could not be obtained"), result.toString());
            assertFalse(AFFINITY.matcher(result.output()).find(), "no rank runs\n" + result);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "smdev"})
    void withoutTheLibraryDisplayingTheBindingOnlyWarns(String device) throws IOException
    {
        try(FastMpjHome home = FastMpjHome.extract(tmp, "no-display-" + device))
        {
            Files.deleteIfExists(home.path().resolve("lib").resolve(FastMpjHome.JHWLOC_LIBRARY));

            Result result = affinity(home, device, "-display-binding");

            assertEquals(0, result.exitCode(), result.toString());
            assertTrue(result.contains("-display-binding was requested but the hwloc topology could not be obtained"), result.toString());
        }
    }
}
