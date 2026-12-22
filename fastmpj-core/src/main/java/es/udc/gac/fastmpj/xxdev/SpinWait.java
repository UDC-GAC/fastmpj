package es.udc.gac.fastmpj.xxdev;

import java.util.concurrent.locks.LockSupport;

/**
 * The pause of a loop that polls for something that another thread or process will do, such as a message: {@code pause()} is called each time
 * that the condition is false, and one object is used for one wait.
 * <p>
 * A wait that ends soon must not notice it later than a loop without a pause would, and one that does not must not take a processor
 * for all that time (nor the one of the process that has to send the message, when there are more processes than processors). So it
 * has three phases: {@link #SPINS} plain turns of the loop, which cost nothing and are as fast as having no pause (they take a few
 * microseconds); {@link #YIELDS} calls to {@link Thread#yield()} (about a millisecond when no other thread wants the processor); and
 * after that, {@link #PARK_NANOS} of rest at each pause, so a message that arrives that late is noticed up to about 50 microseconds
 * later (the minimum that Linux gives to a rest), which is a small part of a wait that has lasted milliseconds.
 * <p>
 * {@link Thread#onSpinWait()} is not used in the first phase: it adds 10 to 25 percent to the latency of smdev with messages of 1 byte to 4 KiB.
 */
public final class SpinWait
{
    enum Phase
    {
        SPIN, YIELD, PARK
    }

    static final int SPINS = 10_000;
    static final int YIELDS = 10_000;
    static final long PARK_NANOS = 50_000L;

    private int pauses;

    public void pause()
    {
        int done = pauses;

        if(done < SPINS)
            pauses = done + 1;
        else if(done < SPINS + YIELDS)
        {
            pauses = done + 1;
            Thread.yield();
        }
        else
            LockSupport.parkNanos(PARK_NANOS);
    }

    Phase phase()
    {
        if(pauses < SPINS)
            return Phase.SPIN;

        return pauses < SPINS + YIELDS ? Phase.YIELD : Phase.PARK;
    }
}
