package mpi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class MPIExceptionTest
{
    @Test
    void withoutArguments()
    {
        MPIException e = new MPIException();

        assertNull(e.getMessage());
        assertNull(e.getCause());
    }

    @Test
    void withAMessage()
    {
        MPIException e = new MPIException("bad rank");

        assertEquals("bad rank", e.getMessage());
        assertNull(e.getCause());
    }

    @Test
    void withACause()
    {
        Throwable cause = new IllegalStateException("inner");
        MPIException e = new MPIException(cause);

        assertSame(cause, e.getCause());
        assertEquals(cause.toString(), e.getMessage());
    }

    @Test
    void withAMessageAndACause()
    {
        Throwable cause = new IllegalStateException("inner");
        MPIException e = new MPIException("outer", cause);

        assertEquals("outer", e.getMessage());
        assertSame(cause, e.getCause());
    }

    @Test
    void itIsUncheckedSoThatTheApiNeedsNoThrowsClause()
    {
        assertEquals(RuntimeException.class, MPIException.class.getSuperclass());
    }
}
