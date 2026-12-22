package es.udc.gac.fastmpj.xxdev.smdev;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The protocol switch limit ({@code -psl}) is the message size <em>above</em> which a device changes from the eager protocol to the
 * rendezvous protocol (docs/devices.md), as niodev and ibvx do: a message of exactly {@code psl} bytes is still eager. An eager send of
 * smdev is complete at once, without a receive that matches it; a rendezvous send completes when the receiver takes the message. The
 * process sends to itself, so no other thread is needed and nothing posts a receive.
 */
class SMEagerLimitTest
{
    private static final int PSL = 64;

    @AfterEach
    void finish()
    {
        SMDeviceUtils.finish();
    }

    private static boolean completesAtOnce(Object buf, int count)
    {
        SMDeviceUtils.init(1, 0, PSL);

        return SMDeviceUtils.isend(buf, 0, count, SMDeviceUtils.id(0), 1, 0, 0, SMDeviceUtils.SEND).isCompleted();
    }

    @Test
    void aMessageOfOneByteLessThanTheLimitIsEager()
    {
        assertTrue(completesAtOnce(new byte[PSL - 1], PSL - 1));
    }

    @Test
    void aMessageOfExactlyTheLimitIsEager()
    {
        assertTrue(completesAtOnce(new byte[PSL], PSL), "bytes == psl is not above the limit");
    }

    @Test
    void aMessageOfOneByteMoreThanTheLimitIsRendezvous()
    {
        assertFalse(completesAtOnce(new byte[PSL + 1], PSL + 1));
    }

    @Test
    void theLimitIsInBytesAndNotInElements()
    {
        assertTrue(completesAtOnce(new double[PSL / 8], PSL / 8), "8 doubles are 64 bytes, the limit");
        SMDeviceUtils.finish();
        assertFalse(completesAtOnce(new double[PSL / 8 + 1], PSL / 8 + 1), "9 doubles are 72 bytes");
    }

    @Test
    void aSerializedMessageOfExactlyTheLimitIsEager() throws IOException
    {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        try(ObjectOutputStream oos = new ObjectOutputStream(baos))
        {
            oos.writeObject("x");
        }

        int serialized = baos.size();

        SMDeviceUtils.init(1, 0, serialized);
        assertTrue(SMDeviceUtils.isend(new Object[] {"x"}, 0, 1, SMDeviceUtils.id(0), 1, 0, 0, SMDeviceUtils.SEND).isCompleted(),
                "a serialized message of " + serialized + " bytes with a limit of " + serialized);
    }
}
