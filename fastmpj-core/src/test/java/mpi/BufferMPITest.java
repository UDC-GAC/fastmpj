package mpi;

import java.lang.reflect.Array;

import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The buffer that {@code MPI.Buffer_attach} gives to the buffered sends: an array of the Java type of its datatype, with
 * the number of items that was asked for, and the space of that array that the sends that have not been delivered hold (MPI-1.3 3.6: each of them keeps its own part
 * of the buffer until it is delivered, and a send that does not fit in what is left is an error).
 */
class BufferMPITest
{
    private static void assertBuffer(Datatype type, Class<?> item, int count)
    {
        BufferMPI buffer = new BufferMPI(count, type);

        assertEquals(item, buffer.getBufferClass(), "class of the items");
        assertEquals(item, buffer.getArray().getClass().getComponentType(), "class of the array");
        assertEquals(count, Array.getLength(buffer.getArray()));
        assertEquals(count, buffer.getBufferLentgh());
        assertSame(type, buffer.getDatatype());
    }

    @Test
    void everyBasicTypeGivesAnArrayOfItsJavaType()
    {
        assertBuffer(MPI.BYTE, byte.class, 5);
        assertBuffer(MPI.CHAR, char.class, 5);
        assertBuffer(MPI.SHORT, short.class, 5);
        assertBuffer(MPI.BOOLEAN, boolean.class, 5);
        assertBuffer(MPI.INT, int.class, 5);
        assertBuffer(MPI.LONG, long.class, 5);
        assertBuffer(MPI.FLOAT, float.class, 5);
        assertBuffer(MPI.DOUBLE, double.class, 5);
        assertBuffer(MPI.OBJECT, Object.class, 5);
    }

    @Test
    void aBufferCanBeEmpty()
    {
        assertBuffer(MPI.INT, int.class, 0);
    }

    @Test
    void aContiguousTypeHoldsItsItemsTimesTheCount()
    {
        BufferMPI buffer = new BufferMPI(4, Datatype.Contiguous(3, MPI.DOUBLE));

        assertEquals(double.class, buffer.getBufferClass());
        assertEquals(12, Array.getLength(buffer.getArray()));
        assertEquals(4, buffer.getBufferLentgh());
    }

    @Test
    void aBufferOfPackedHoldsBytes() throws MPIException
    {
        // The elements of MPI.PACKED are Java bytes (mpiJava 1.2 3.2)
        assertEquals(byte[].class, new BufferMPI(4, MPI.PACKED).getArray().getClass());
    }

    @Test
    void theTypesThatMarkBoundsHaveNoArray()
    {
        assertThrows(MPIException.class, () -> new BufferMPI(4, MPI.LB));
        assertThrows(MPIException.class, () -> new BufferMPI(4, MPI.UB));
    }

    @Test
    void freeingTheBufferReleasesWhatItHolds()
    {
        BufferMPI buffer = new BufferMPI(4, MPI.INT);

        assertNotNull(buffer.getArray());

        buffer.free();

        assertNull(buffer.getArray());
        assertNull(buffer.getBufferClass());
        assertNull(buffer.getDatatype());
    }

    /** A send of a device that is delivered when the test says so. */
    private static final class FakeSend extends es.udc.gac.fastmpj.xxdev.Request
    {
        boolean delivered, failed, waited;

        @Override
        public Status iwait()
        {
            waited = true;
            delivered = true;

            if(failed)
                throw new XxDevException("the send failed");

            return new Status();
        }

        @Override
        public Status itest()
        {
            if(!delivered)
                return null;

            if(failed)
                throw new XxDevException("the send failed");

            return new Status();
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

    private static BufferMPI.Block hold(BufferMPI buffer, int elements, FakeSend send)
    {
        BufferMPI.Block block = buffer.reserve(elements);

        assertNotNull(block, "room for " + elements + " elements");
        buffer.attach(block, send);

        return block;
    }

    @Test
    void eachSendKeepsItsOwnPartOfTheBuffer()
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);

        assertEquals(0, hold(buffer, 3, new FakeSend()).start);
        assertEquals(3, hold(buffer, 4, new FakeSend()).start);
        assertEquals(7, hold(buffer, 3, new FakeSend()).start);
    }

    @Test
    void aSendThatDoesNotFitInWhatIsLeftHasNoRoom()
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);

        hold(buffer, 6, new FakeSend());
        assertNull(buffer.reserve(5));
        assertEquals(6, hold(buffer, 4, new FakeSend()).start);
        assertNull(buffer.reserve(1));
    }

    @Test
    void aMessageLongerThanTheBufferHasNoRoomEvenIfItIsEmpty()
    {
        assertNull(new BufferMPI(10, MPI.INT).reserve(11));
        assertEquals(0, new BufferMPI(10, MPI.INT).reserve(10).start);
    }

    @Test
    void theSpaceOfAMessageThatHasBeenDeliveredIsUsedAgain()
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);
        FakeSend first = new FakeSend(), second = new FakeSend();

        hold(buffer, 5, first);
        hold(buffer, 5, second);
        assertNull(buffer.reserve(1));

        second.delivered = true;
        assertEquals(5, hold(buffer, 5, new FakeSend()).start);

        first.delivered = true;
        assertEquals(0, hold(buffer, 3, new FakeSend()).start);
    }

    @Test
    void aSendThatFailedHoldsNothingAnymore()
    {
        BufferMPI buffer = new BufferMPI(4, MPI.INT);
        FakeSend send = new FakeSend();

        hold(buffer, 4, send);
        send.delivered = true;
        send.failed = true;
        assertEquals(0, buffer.reserve(4).start);
    }

    @Test
    void aGapInTheMiddleIsUsedAndTheFragmentsAreNotJoined()
    {
        BufferMPI buffer = new BufferMPI(12, MPI.INT);
        FakeSend middle = new FakeSend();

        hold(buffer, 3, new FakeSend());
        hold(buffer, 3, middle);
        hold(buffer, 3, new FakeSend());
        middle.delivered = true;

        // 3 elements are free at 3 and 3 at 9: the first that is big enough, and what is left is two pieces
        assertEquals(3, hold(buffer, 2, new FakeSend()).start);
        assertEquals(9, hold(buffer, 2, new FakeSend()).start);
        assertNull(buffer.reserve(2));
        assertEquals(5, hold(buffer, 1, new FakeSend()).start);
        assertEquals(11, hold(buffer, 1, new FakeSend()).start);
    }

    @Test
    void whatIsReservedButNotSentYetIsInUseUntilItIsReleased()
    {
        BufferMPI buffer = new BufferMPI(4, MPI.INT);
        BufferMPI.Block block = buffer.reserve(4);

        assertNull(buffer.reserve(1));
        buffer.release(block);
        assertEquals(0, buffer.reserve(4).start);
    }

    @Test
    void anEmptyMessageNeedsNoSpace()
    {
        BufferMPI buffer = new BufferMPI(2, MPI.INT);

        hold(buffer, 2, new FakeSend());
        assertEquals(0, buffer.reserve(0).start);
    }

    @Test
    void detachingWaitsForEverySendThatIsNotDelivered() throws MPIException
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);
        FakeSend a = new FakeSend(), b = new FakeSend(), c = new FakeSend();

        hold(buffer, 2, a);
        hold(buffer, 2, b);
        hold(buffer, 2, c);
        c.delivered = true;
        buffer.drain();
        assertTrue(a.waited && b.waited, "the sends that were not delivered have been waited for");
        assertEquals(0, buffer.reserve(10).start);
    }

    @Test
    void detachingDoesNotWaitForAPartThatNoSendStartedOn() throws MPIException
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);

        assertNotNull(buffer.reserve(4));
        buffer.drain();
        assertEquals(0, buffer.reserve(10).start);
    }

    @Test
    void aSendThatFailedIsReportedWhenTheBufferIsDrainedAfterWaitingForTheOthers()
    {
        BufferMPI buffer = new BufferMPI(10, MPI.INT);
        FakeSend bad = new FakeSend(), good = new FakeSend();

        bad.failed = true;
        hold(buffer, 2, bad);
        hold(buffer, 2, good);
        assertThrows(MPIException.class, buffer::drain);
        assertTrue(good.waited);
    }

    @Test
    void aBufferOfBytesCountsItsSpaceInBytesAndKeepsTheArrayOfTheCaller()
    {
        byte[] bytes = new byte[10];
        BufferMPI buffer = new BufferMPI(bytes);

        assertSame(bytes, buffer.getArray());
        assertEquals(10, buffer.getBufferLentgh());
        assertTrue(buffer.isBytes());
        assertTrue(!new BufferMPI(4, MPI.INT).isBytes());

        hold(buffer, 6, new FakeSend());
        assertNull(buffer.reserve(5));
        assertEquals(6, hold(buffer, 4, new FakeSend()).start);
    }

    @Test
    void theSizeOfAMessageIsTheSpaceItNeedsInBytes() throws MPIException
    {
        // The size is of the elements that the message holds (an array of the base type), whatever the type of the items
        assertEquals(12, BufferMPI.messageSize(new int[3], 3, MPI.INT));
        assertEquals(16, BufferMPI.messageSize(new double[2], 2, MPI.DOUBLE));
        assertEquals(5, BufferMPI.messageSize(new byte[5], 5, MPI.BYTE));
        assertEquals(10, BufferMPI.messageSize(new char[5], 5, MPI.CHAR));
        assertEquals(0, BufferMPI.messageSize(new int[0], 0, MPI.INT));

        // 3 items of a vector type of 2 blocks of 2 ints: only the 12 ints of the blocks are sent, not the gaps between them
        assertEquals(3 * 4 * 4, BufferMPI.messageSize(new int[12], 12, Datatype.Vector(2, 2, 3, MPI.INT)));
    }

    @Test
    void theSizeOfAMessageOfObjectsIsTheSizeOfTheirSerialization() throws MPIException
    {
        Object[] objects = {"one", new int[] {1, 2, 3}, null};
        Object[] sent = {objects[1], objects[2]};

        assertEquals(ObjectBasicDatatype.packObject(sent, 0, 2).length, BufferMPI.messageSize(sent, 2, MPI.OBJECT));
        assertTrue(BufferMPI.messageSize(sent, 2, MPI.OBJECT) > 0);
        assertTrue(BufferMPI.messageSize(objects, 3, MPI.OBJECT) > BufferMPI.messageSize(sent, 2, MPI.OBJECT));
    }

    @Test
    void theSizeOfAMessageIsNotLimitedToAnInt() throws MPIException
    {
        assertEquals(8_000_000_000L, BufferMPI.messageSize(null, 1_000_000_000, MPI.DOUBLE));
        assertNull(new BufferMPI(new byte[10]).reserve(8_000_000_000L));
    }
}
