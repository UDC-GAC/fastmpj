package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An exception that nobody catches in a thread of the device (the selector, a rendezvous transfer) used to end only that
 * thread: the rank went on waiting for a message that never came and the job hung. Now the rank ends, so the runtime
 * aborts the job.
 */
class NIOThreadFailureHandlerTest
{
    private static String err(Runnable action)
    {
        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();

        System.setErr(new PrintStream(captured, true));

        try
        {
            action.run();
        }
        finally
        {
            System.setErr(original);
        }

        return captured.toString();
    }

    @Test
    void theRankExitsWithCode1AndSaysWhichThreadFailedAndWhy()
    {
        List<Integer> exits = new ArrayList<>();
        NIOThreadFailureHandler handler = new NIOThreadFailureHandler(exits::add);
        Thread thread = new Thread(() -> {}, "selector-under-test");

        String message = err(() -> handler.uncaughtException(thread, new IllegalStateException("the pool is corrupt")));

        assertEquals(List.of(1), exits);
        assertTrue(message.contains("selector-under-test"), message);
        assertTrue(message.contains("IllegalStateException: the pool is corrupt"), message);
        assertTrue(message.contains("job is aborted"), message);
    }

    @Test
    void theStackTraceIsPrinted()
    {
        NIOThreadFailureHandler handler = new NIOThreadFailureHandler(code -> {});

        String message = err(() -> handler.uncaughtException(Thread.currentThread(), new RuntimeException("boom")));

        assertTrue(message.contains("\tat "), message);
    }

    @Test
    void theThreadsOfTheDeviceUseIt()
    {
        assertInstanceOf(NIOThreadFailureHandler.class, new NIOSelectorThread().getUncaughtExceptionHandler());
        assertInstanceOf(NIOThreadFailureHandler.class, NIORendezvousSenders.newThread(() -> {}).getUncaughtExceptionHandler());
    }
}
