package es.udc.gac.fastmpj.xxdev;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpinWaitTest
{
    private static SpinWait paused(int times)
    {
        SpinWait wait = new SpinWait();

        for(int i = 0; i < times; i++)
            wait.pause();

        return wait;
    }

    @Test
    void aWaitSpinsFirstThenYieldsAndThenParks()
    {
        assertEquals(SpinWait.Phase.SPIN, new SpinWait().phase());
        assertEquals(SpinWait.Phase.SPIN, paused(SpinWait.SPINS - 1).phase());
        assertEquals(SpinWait.Phase.YIELD, paused(SpinWait.SPINS).phase());
        assertEquals(SpinWait.Phase.YIELD, paused(SpinWait.SPINS + SpinWait.YIELDS - 1).phase());
        assertEquals(SpinWait.Phase.PARK, paused(SpinWait.SPINS + SpinWait.YIELDS).phase());
    }

    @Test
    void theFirstPausesDoNotWaitAtAll()
    {
        SpinWait wait = new SpinWait();
        long start = System.nanoTime();

        for(int i = 0; i < SpinWait.SPINS; i++)
            wait.pause();

        // A plain spin is a counter, so the phase takes microseconds, but a shared CI runner took 4-5 ms because of the
        // scheduler and the JIT. The limit is a tenth of what the same number of parks would take at least (SPINS * PARK_NANOS).
        long elapsed = System.nanoTime() - start;

        assertTrue(elapsed < SpinWait.SPINS * SpinWait.PARK_NANOS / 10, "the spinning phase took " + elapsed + " ns");
    }

    @Test
    void theLastPhaseGivesUpTheProcessorForAWhileAtEachPause()
    {
        SpinWait wait = paused(SpinWait.SPINS + SpinWait.YIELDS);
        long start = System.nanoTime();

        for(int i = 0; i < 100; i++)
            wait.pause();

        // parkNanos may return early, but not each of 100 times
        assertTrue(System.nanoTime() - start >= 100 * SpinWait.PARK_NANOS / 2, "100 pauses took " + (System.nanoTime() - start) + " ns");
        assertEquals(SpinWait.Phase.PARK, wait.phase());
    }

    @Test
    void aWaitThatNeverEndsDoesNotOverflowTheCounter()
    {
        SpinWait wait = paused(SpinWait.SPINS + SpinWait.YIELDS + 10);

        assertEquals(SpinWait.Phase.PARK, wait.phase());
    }
}
