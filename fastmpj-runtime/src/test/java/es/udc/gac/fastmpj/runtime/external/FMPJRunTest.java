package es.udc.gac.fastmpj.runtime.external;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FMPJRunTest
{
    static String[] received;

    public static class Fails
    {
        public static void main(String[] args)
        {
            throw new IllegalStateException("the application broke");
        }
    }

    public static class Works
    {
        public static void main(String[] args)
        {
            received = args;
        }
    }

    @Test
    void theMainMethodOfTheApplicationGetsItsArguments()
    {
        FMPJRun.startMainMethod(Works.class.getName(), new String[] { "a", "b" });

        assertEquals(2, received.length);
        assertEquals("b", received[1]);
    }

    @Test
    void anExceptionOfTheApplicationIsReportedAndNotTheReflectionThatInvokedIt()
    {
        FMPJRuntimeException error = assertThrows(FMPJRuntimeException.class, () -> FMPJRun.startMainMethod(Fails.class.getName(), new String[0]));

        assertTrue(error.getMessage().contains("the application broke"), error.getMessage());
        assertTrue(error.getCause() instanceof IllegalStateException, String.valueOf(error.getCause()));
    }

    @Test
    void aClassThatDoesNotExistIsAnError()
    {
        FMPJRuntimeException error = assertThrows(FMPJRuntimeException.class, () -> FMPJRun.startMainMethod("no.such.Application", new String[0]));

        assertTrue(error.getCause() instanceof ClassNotFoundException, String.valueOf(error.getCause()));
    }
}
