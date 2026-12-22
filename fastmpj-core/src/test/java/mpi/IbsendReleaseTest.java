package mpi;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A buffered send keeps its part of the attached buffer until the device has delivered it (MPI-1.3 3.6). If the send does not start, the part
 * is free again at once: a process that survives a failed send must still be able to use the whole buffer. The device is a stub that fails the
 * first send. The checks of the destination ({@code Bsend} and {@code Ibsend}) are also fixed here.
 */
class IbsendReleaseTest
{
    private static final class StubRequest extends es.udc.gac.fastmpj.xxdev.Request
    {
        private final StubDevice device;

        StubRequest(StubDevice device)
        {
            this.device = device;
        }

        @Override
        public Status iwait()
        {
            if(device.needsReceive)
                throw new IllegalStateException("the send waits for a receive that nobody posted");

            return null;
        }

        @Override
        public Status itest()
        {
            return null;
        }

        @Override
        public void free()
        {}

        @Override
        public boolean cancel()
        {
            return false;
        }
    }

    private static final class StubDevice extends Device
    {
        boolean failNext;
        /** The sends are of the rendezvous protocol: they only complete when the receiver posts its receive, which never happens here */
        boolean needsReceive;
        int sends;

        @Override
        public es.udc.gac.fastmpj.xxdev.Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context) throws XxDevException
        {
            if(failNext)
            {
                failNext = false;
                throw new XxDevException("the device fails");
            }

            sends++;
            return new StubRequest(this);
        }

        @Override
        public ProcessID[] init(String[] args)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProcessID id()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void finish()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public es.udc.gac.fastmpj.xxdev.Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void ssend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public es.udc.gac.fastmpj.xxdev.Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status probe(ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status iprobe(ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getThreadLevelSupport()
        {
            throw new UnsupportedOperationException();
        }
    }

    private StubDevice device;
    private Intracomm comm;

    @BeforeEach
    void communicatorOfTwoProcesses()
    {
        device = new StubDevice();
        comm = new Intracomm(device, new Group(new ProcessID[] {new ProcessID(0), new ProcessID(1)}, 0), 10);
    }

    @AfterEach
    void detach() throws MPIException
    {
        MPI.Buffer_detach();
    }

    @Test
    void aSendThatDoesNotStartGivesBackItsPartOfTheBuffer() throws MPIException
    {
        MPI.Buffer_attach(new byte[16]);
        device.failNext = true;

        assertThrows(MPIException.class, () -> comm.Ibsend(new int[4], 0, 4, MPI.INT, 1, 0));

        // The 16 bytes of the buffer are all the room that the message needs: the part of the failed send must be free
        assertNotNull(comm.Ibsend(new int[4], 0, 4, MPI.INT, 1, 0));
        assertEquals(1, device.sends);
    }

    @Test
    void aMessageThatDoesNotFitIsAnErrorThatSaysHowMuchRoomItNeeds() throws MPIException
    {
        MPI.Buffer_attach(new byte[8]);

        MPIException e = assertThrows(MPIErrBuffer.class, () -> comm.Ibsend(new int[4], 0, 4, MPI.INT, 1, 0));

        assertTrue(e.getMessage().contains("no room for 16 bytes"), e.getMessage());
        assertEquals(0, device.sends);
    }

    @Test
    void withoutAnAttachedBufferTheSendIsAnError()
    {
        MPIException e = assertThrows(MPIErrBuffer.class, () -> comm.Ibsend(new int[1], 0, 1, MPI.INT, 1, 0));

        assertTrue(e.getMessage().contains("Comm.Ibsend()") && e.getMessage().contains("no buffer attached"), e.getMessage());
    }

    @Test
    void theDestinationIsCheckedWithTheNameOfTheMethod() throws MPIException
    {
        MPI.Buffer_attach(new byte[64]);

        MPIException negative = assertThrows(MPIErrRank.class, () -> comm.Ibsend(new int[1], 0, 1, MPI.INT, -1, 0));
        MPIException beyond = assertThrows(MPIErrRank.class, () -> comm.Ibsend(new int[1], 0, 1, MPI.INT, 2, 0));
        MPIException bsendNegative = assertThrows(MPIErrRank.class, () -> comm.Bsend(new int[1], 0, 1, MPI.INT, -1, 0));
        MPIException bsendBeyond = assertThrows(MPIErrRank.class, () -> comm.Bsend(new int[1], 0, 1, MPI.INT, 2, 0));

        assertEquals("Error in Comm.Ibsend() method: requested negative message destination <-1>.", negative.getMessage());
        assertEquals("Error in Comm.Ibsend() method: requested message destination <2> does not exist in communicator of size <2>.", beyond.getMessage());
        assertEquals("Error in Comm.Bsend() method: requested negative message destination <-1>.", bsendNegative.getMessage());
        assertEquals("Error in Comm.Bsend() method: requested message destination <2> does not exist in communicator of size <2>.", bsendBeyond.getMessage());
        assertEquals(0, device.sends);
    }

    @Test
    void theWaitForABufferedSendDoesNotWaitForTheReceiveButTheBufferStaysReserved() throws MPIException
    {
        MPI.Buffer_attach(new byte[16]);
        device.needsReceive = true;

        Request request = comm.Ibsend(new int[4], 0, 4, MPI.INT, 1, 0);

        // MPI-1.3 3.7.3: if the send mode is buffered the send-complete call is local and must succeed whatever the state of the receive
        assertNotNull(request.Wait());
        assertNotNull(request.Test());

        // The device has not delivered the message, so the 16 bytes of the buffer are still its own
        assertThrows(MPIErrBuffer.class, () -> comm.Ibsend(new int[4], 0, 4, MPI.INT, 1, 0));
        assertEquals(1, device.sends);

        // The receive is posted at last: the detach waits for the message, which the device delivers now
        device.needsReceive = false;
    }

    @Test
    void aSendToNoOneDoesNothingAndNeedsNoBuffer() throws MPIException
    {
        assertNotNull(comm.Ibsend(new int[1], 0, 1, MPI.INT, MPI.PROC_NULL, 0));
        comm.Bsend(new int[1], 0, 1, MPI.INT, MPI.PROC_NULL, 0);
        assertEquals(0, device.sends);
    }
}
