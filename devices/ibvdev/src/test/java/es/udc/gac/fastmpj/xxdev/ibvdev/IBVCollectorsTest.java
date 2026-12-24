package es.udc.gac.fastmpj.xxdev.ibvdev;

import java.io.File;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The collectors with which ibvdev keeps the memory of the large messages registered: the names are those of the virtual machine that runs the test. */
class IBVCollectorsTest
{
    /** Prints the answer for the collector of its own virtual machine */
    static final class Answer
    {
        public static void main(String[] args)
        {
            System.exit(IBVCollectors.memoryIsFreedOnlyInCollections() ? 10 : 11);
        }
    }

    /* 10: it is kept; 11: it is not; 1: this virtual machine does not have the collector */
    private static int with(String collector) throws Exception
    {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Process process = new ProcessBuilder(java, "-XX:+UnlockExperimentalVMOptions", "-XX:+" + collector, "-cp", classPath, Answer.class.getName())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "the virtual machine ends");
        return process.exitValue();
    }

    @Test
    void theCollectorsThatFreeMemoryWhileTheProgramIsStopped() throws Exception
    {
        assertEquals(10, with("UseG1GC"), "G1");
        assertEquals(10, with("UseParallelGC"), "parallel");
        assertEquals(10, with("UseSerialGC"), "serial");
    }

    @Test
    void theCollectorsThatFreeMemoryWhileTheProgramRuns() throws Exception
    {
        assertTrue(with("UseZGC") != 10, "ZGC");
        assertTrue(with("UseShenandoahGC") != 10, "Shenandoah");
    }

    @Test
    void aCollectorThatIsNotKnown()
    {
        assertFalse(IBVCollectors.memoryIsFreedOnlyInCollections(List.of("G1 Young Generation", "Another one")));
        assertFalse(IBVCollectors.memoryIsFreedOnlyInCollections(List.of()));
    }
}
