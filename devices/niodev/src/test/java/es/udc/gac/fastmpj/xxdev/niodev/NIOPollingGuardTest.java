package es.udc.gac.fastmpj.xxdev.niodev;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The ranks of a node use at most half of its processors for polling to be allowed: the other half is left to what the node needs while the ranks
 * compute (the network processing of the operating system, the JVM). It holds with the progress driver too: NPB CG with 16 ranks on 20 processors ran
 * slower and used more CPU with polling than without.
 */
class NIOPollingGuardTest
{
    @Test
    void polls_whenEveryRankHasTwoProcessors()
    {
        assertTrue(NIODeviceUtil.pollingAllowed(1, 2));
        assertTrue(NIODeviceUtil.pollingAllowed(8, 20));
        assertTrue(NIODeviceUtil.pollingAllowed(10, 20));
    }

    @Test
    void doesNotPoll_whenRanksNeedMoreThanHalfTheProcessors()
    {
        assertFalse(NIODeviceUtil.pollingAllowed(11, 20));
        assertFalse(NIODeviceUtil.pollingAllowed(16, 20));
        assertFalse(NIODeviceUtil.pollingAllowed(2, 3));
        assertFalse(NIODeviceUtil.pollingAllowed(1, 1));
    }
}
