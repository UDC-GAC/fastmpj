package es.udc.gac.fastmpj.xxdev.ibvdev;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The range of the protocol switch limit that IBVDevice asks {@code DeviceUtil.getPsl} for has to be the range that IBVX applies to its rendezvous threshold
 * (IBVX_RNDV_THRESHOLD_MIN and IBVX_RNDV_THRESHOLD_MAX in native/ibvx/src/ibvx_priv.h). If they differ, IBVX changes the value without Java knowing, and the
 * device would believe that a message is eager (a blocking send that does not wait for the receive) when IBVX sends it with the rendezvous protocol. The
 * constants are compile-time constants, so the class is not initialized and the native library is not needed.
 */
class IBVDeviceLimitsTest
{
    private static final Path HEADER = Path.of("..", "..", "native", "ibvx", "src", "ibvx_priv.h");

    private static int limitInHeader(String name) throws IOException
    {
        Matcher matcher = Pattern.compile("#define\\s+" + name + "\\s+(\\d+)").matcher(Files.readString(HEADER));

        assertTrue(matcher.find(), name + " is not defined in " + HEADER);

        return Integer.parseInt(matcher.group(1));
    }

    @Test
    void theRangeIsTheOneOfIbvx() throws IOException
    {
        assumeTrue(Files.exists(HEADER), "the sources of IBVX are not here: " + HEADER.toAbsolutePath());

        assertEquals(limitInHeader("IBVX_RNDV_THRESHOLD_MIN"), IBVDevice.RNDV_THRESHOLD_MIN);
        assertEquals(limitInHeader("IBVX_RNDV_THRESHOLD_MAX"), IBVDevice.RNDV_THRESHOLD_MAX);
    }

    @Test
    void theLimitOfTheDeviceIsInItsRange()
    {
        assertTrue(IBVDevice.DEFAULT_PSL >= IBVDevice.RNDV_THRESHOLD_MIN && IBVDevice.DEFAULT_PSL <= IBVDevice.RNDV_THRESHOLD_MAX, "the default is " + IBVDevice.DEFAULT_PSL);
    }
}
