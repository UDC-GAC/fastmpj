package es.udc.gac.fastmpj.it;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Ports;
import es.udc.gac.fastmpj.it.harness.Result;
import es.udc.gac.fastmpj.it.harness.TestApps;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every device of the device layer ({@code es.udc.gac.fastmpj.xxdev.Device}) rejects a call with arguments that cannot be
 * communicated (not an array, a range outside the array, negative values, null) with an {@code XxDevException}, as the
 * devices that share {@code DeviceUtil.getDatatype} do: the callers rely on it, and a device that lets the call go
 * on fails later with another exception, or waits for a message that no one sends.
 */
class DeviceArgumentsIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private static final List<String> BAD_CASES = List.of("notAnArray", "notAnArrayWithTwo", "objectsOverflowByCount", "objectsOverflowByLength",
            "objectsOffsetAtTheEnd", "primitivesOverflow", "negativeOffset", "negativeCount", "nullBuffer");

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

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"niodev,send", "niodev,ssend", "niodev,isend", "niodev,issend", "niodev,recv", "niodev,irecv", "smdev,send", "smdev,ssend",
            "smdev,isend", "smdev,issend", "smdev,recv", "smdev,irecv"})
    void invalidArgumentsAreRejectedAndValidOnesStillWork(String device, String operation)
    {
        Result result = fastmpj.runIn(tmp, TIMEOUT, "fmpjrun", "-np", "2", "-dev", device, "-dport", String.valueOf(Ports.freeRange(2)), "-cp",
                TestApps.classes().toString(), "-class", TestApps.DEVICE_ARGS, operation);

        assertFalse(result.timedOut(), "the job is still running after " + TIMEOUT.toSeconds() + " s\n" + result);

        for(String badCase : BAD_CASES)
            assertTrue(result.output().lines().anyMatch((operation + " " + badCase + ": XxDevException")::equals), badCase + "\n" + result);

        assertTrue(result.output().lines().anyMatch((operation + " valid: ok")::equals), result.toString());
        assertEquals(0, result.exitCode(), result.toString());
    }
}
