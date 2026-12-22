package es.udc.gac.fastmpj.xxdev.smdev.unshared;

import es.udc.gac.fastmpj.xxdev.smdev.SMDeviceUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A send of smdev with at most {@code psl} bytes is a copy in memory that is complete at once, whether or not the receive has been
 * posted, so the collectives may send first and receive afterwards (Alltoall does, which is twice as fast as posting the receives first
 * with small messages). Above {@code psl} the send waits for its receive and that order would deadlock: the device must say so.
 */
class SMDeviceEagerAnswerTest
{
    private static final int PSL = 64;

    @AfterEach
    void finish()
    {
        SMDeviceUtils.finish();
    }

    @Test
    void aSendOfUpToTheLimitCompletesWithoutTheReceive()
    {
        SMDeviceUtils.init(1, 0, PSL);

        assertTrue(new SMDevice().sendCompletesBeforeReceive(1));
        assertTrue(new SMDevice().sendCompletesBeforeReceive(PSL - 1));
        assertTrue(new SMDevice().sendCompletesBeforeReceive(PSL), "a message of exactly psl bytes is eager");
    }

    @Test
    void aSendAboveTheLimitWaitsForTheReceive()
    {
        SMDeviceUtils.init(1, 0, PSL);

        assertFalse(new SMDevice().sendCompletesBeforeReceive(PSL + 1));
        assertFalse(new SMDevice().sendCompletesBeforeReceive(Integer.MAX_VALUE));
    }

    @Test
    void theAnswerFollowsTheLimitOfTheRun()
    {
        SMDeviceUtils.init(1, 0, 1024);

        assertTrue(new SMDevice().sendCompletesBeforeReceive(1024));
        assertFalse(new SMDevice().sendCompletesBeforeReceive(1025));
    }
}
