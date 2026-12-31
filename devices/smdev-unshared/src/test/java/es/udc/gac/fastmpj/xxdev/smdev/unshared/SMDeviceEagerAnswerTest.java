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

        for(String property : new String[] {"mpj.rank", "mpj.nprocs", "xxdev.psl"})
            System.clearProperty(property);
    }

    /** Starts the device as the runtime does, with this value of the limit: 0 is what it gives when the user did not choose one. */
    private static SMDevice started(String psl)
    {
        System.setProperty("mpj.rank", "0");
        System.setProperty("mpj.nprocs", "1");
        System.setProperty("xxdev.psl", psl);

        SMDevice device = new SMDevice();

        device.init(new String[0]);

        return device;
    }

    @Test
    void withoutALimitOfTheUserTheDeviceUsesItsOwn()
    {
        SMDevice device = started("0");

        assertTrue(device.sendCompletesBeforeReceive(8192));
        assertFalse(device.sendCompletesBeforeReceive(8193));
    }

    @Test
    void theLimitOfTheUserWins()
    {
        SMDevice device = started("65536");

        assertTrue(device.sendCompletesBeforeReceive(65536));
        assertFalse(device.sendCompletesBeforeReceive(65537));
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
