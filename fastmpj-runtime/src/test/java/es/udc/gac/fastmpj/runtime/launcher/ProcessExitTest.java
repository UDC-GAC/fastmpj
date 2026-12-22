package es.udc.gac.fastmpj.runtime.launcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessExitTest
{
    /* A command that has not terminated yet (exit == null) or has terminated with a code and printed some text. */
    private static final class FakeProcess extends Process
    {
        private final Integer exit;
        private final InputStream output;

        FakeProcess(Integer exit, InputStream output)
        {
            this.exit = exit;
            this.output = output;
        }

        FakeProcess(Integer exit, String output)
        {
            this(exit, new ByteArrayInputStream(output.getBytes(StandardCharsets.UTF_8)));
        }

        @Override
        public int exitValue()
        {
            if(exit == null)
                throw new IllegalThreadStateException();

            return exit;
        }

        @Override
        public InputStream getInputStream()
        {
            return output;
        }

        @Override
        public OutputStream getOutputStream()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public InputStream getErrorStream()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public int waitFor()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void destroy()
        {
        }
    }

    @Test
    void aCommandThatIsRunningHasNotFailed()
    {
        String[] error = new String[2];

        assertFalse(new ProcessExit().failed(new FakeProcess(null, "ignored"), true, 1, error));
        assertNull(error[0]);
        assertNull(error[1]);
    }

    @Test
    void theLinesOfTheOutputAreTheReason()
    {
        String[] error = new String[1];

        assertTrue(new ProcessExit().failed(new FakeProcess(1, "first\n\nlast line"), true, 0, error));
        assertEquals("first last line", error[0]);
    }

    @Test
    void theLastLineIsKeptEvenWithoutNewline()
    {
        String[] error = new String[1];

        new ProcessExit().failed(new FakeProcess(255, "ssh: Could not resolve hostname x\nName or service not known"), true, 0, error);

        assertEquals("ssh: Could not resolve hostname x Name or service not known", error[0]);
    }

    @Test
    void anyExitFailsWhenAskedTo()
    {
        assertTrue(new ProcessExit().failed(new FakeProcess(0, ""), true, 0, new String[1]));
    }

    @Test
    void onlyANonZeroExitFailsOtherwise()
    {
        assertFalse(new ProcessExit().failed(new FakeProcess(0, "done"), false, 0, new String[1]));
        assertTrue(new ProcessExit().failed(new FakeProcess(3, "boom"), false, 0, new String[1]));
    }

    @Test
    void withoutOutputTheReasonIsUnknown()
    {
        String[] error = new String[1];

        new ProcessExit().failed(new FakeProcess(1, ""), true, 0, error);

        assertEquals("Unknown error", error[0]);
    }

    @Test
    void aReasonFoundBeforeIsKeptWhenThePipeIsEmpty()
    {
        String[] error = { "permission denied" };

        new ProcessExit().failed(new FakeProcess(1, ""), true, 0, error);

        assertEquals("permission denied", error[0]);
    }

    @Test
    void anEmptyReasonFoundBeforeIsReplaced()
    {
        String[] error = { "" };

        new ProcessExit().failed(new FakeProcess(1, ""), true, 0, error);

        assertEquals("Unknown error", error[0]);
    }

    @Test
    void theOutputReplacesTheReasonFoundBefore()
    {
        String[] error = { "old" };

        new ProcessExit().failed(new FakeProcess(1, "new"), true, 0, error);

        assertEquals("new", error[0]);
    }

    @Test
    void aBrokenPipeIsTheReason()
    {
        String[] error = new String[1];
        InputStream broken = new InputStream()
        {
            @Override
            public int read() throws IOException
            {
                throw new IOException("Stream closed");
            }
        };

        assertTrue(new ProcessExit().failed(new FakeProcess(0, broken), false, 0, error));
        assertEquals("Stream closed", error[0]);
    }

    /* One srun starts all the daemons: it is asked for each of them, and the pipe can be read only once. */
    @Test
    void everyDaemonOfOneCommandGetsTheSameReasonFromTheSameProcessExit()
    {
        ProcessExit exit = new ProcessExit();
        Process srun = new FakeProcess(1, "srun: error: Node failure on n2");
        String[] error = new String[3];

        assertTrue(exit.failed(srun, true, 2, error));
        assertTrue(exit.failed(srun, true, 0, error));
        assertTrue(exit.failed(srun, true, 1, error));

        assertEquals("srun: error: Node failure on n2", error[0]);
        assertEquals("srun: error: Node failure on n2", error[1]);
        assertEquals("srun: error: Node failure on n2", error[2]);
    }
}
