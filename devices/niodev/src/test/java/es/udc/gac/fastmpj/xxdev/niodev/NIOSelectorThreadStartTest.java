package es.udc.gac.fastmpj.xxdev.niodev;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The buffer of the message headers belongs to whoever holds the right to progress (see {@link NIOProgress}). The selector thread starts while the thread
 * of the user may already be reading a header with it, so starting the thread must not move the position of the buffer.
 */
class NIOSelectorThreadStartTest
{
    @Test
    void startingTheThreadDoesNotTouchTheHeaderBuffer() throws Exception
    {
        ByteBuffer buffer = NIOByteBufferPool.messageTypeBuffer();
        buffer.clear().position(4); /* a reader has taken the type and not yet the header */

        NIOSelectorThread selectorThread = new NIOSelectorThread();
        selectorThread.stopThread(); /* it runs its start and its end, and no round in between */
        selectorThread.start();
        selectorThread.join(10_000);

        assertFalse(selectorThread.isAlive());
        assertEquals(4, buffer.position());
    }
}
