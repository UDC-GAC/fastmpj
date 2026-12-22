package mpi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@code MPI.Buffer_attach} and {@code MPI.Buffer_detach} (mpiJava 1.2 3.6): the attached buffer is a {@code byte[]}, and the detach returns it. */
class BufferAttachTest
{
    @AfterEach
    void detach() throws MPIException
    {
        MPI.Buffer_detach();
    }

    @Test
    void theDetachReturnsTheArrayThatWasAttached() throws MPIException
    {
        byte[] bytes = new byte[100];

        MPI.Buffer_attach(bytes);
        assertSame(bytes, MPI.Buffer_detach());
    }

    @Test
    void theDetachOfABufferMPIReturnsNull() throws MPIException
    {
        MPI.Buffer_attach(new BufferMPI(10, MPI.INT));
        assertNull(MPI.Buffer_detach());
    }

    @Test
    void theDetachWithNothingAttachedReturnsNull() throws MPIException
    {
        assertNull(MPI.Buffer_detach());
    }

    @Test
    void theBufferIsDetachedOnce() throws MPIException
    {
        MPI.Buffer_attach(new byte[10]);
        MPI.Buffer_detach();
        assertNull(MPI.Buffer_detach());
    }

    @Test
    void aNullBufferCannotBeAttached()
    {
        assertThrows(MPIException.class, () -> MPI.Buffer_attach((byte[]) null));
        assertThrows(MPIException.class, () -> MPI.Buffer_attach((BufferMPI) null));
    }

    @Test
    void onlyOneBufferCanBeAttachedAtATime() throws MPIException
    {
        byte[] first = new byte[10];

        MPI.Buffer_attach(first);
        assertThrows(MPIException.class, () -> MPI.Buffer_attach(new byte[10]));
        assertThrows(MPIException.class, () -> MPI.Buffer_attach(new BufferMPI(10, MPI.INT)));
        assertSame(first, MPI.Buffer_detach());
    }
}
