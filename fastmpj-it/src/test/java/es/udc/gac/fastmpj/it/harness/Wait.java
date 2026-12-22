package es.udc.gac.fastmpj.it.harness;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/** Polling for conditions that depend on other processes. */
public final class Wait
{
    private Wait()
    {}

    /** True as soon as the condition holds, false if it does not within the timeout. */
    public static boolean until(Duration timeout, BooleanSupplier condition)
    {
        long deadline = System.nanoTime() + timeout.toNanos();

        while(true)
        {
            if(condition.getAsBoolean())
                return true;

            if(System.nanoTime() >= deadline)
                return false;

            try
            {
                Thread.sleep(50);
            }
            catch(InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return condition.getAsBoolean();
            }
        }
    }
}
