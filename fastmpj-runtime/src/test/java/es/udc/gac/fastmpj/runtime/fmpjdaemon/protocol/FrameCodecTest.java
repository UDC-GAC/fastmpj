package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The frames {@code u8 type, u32 length, payload}, all numbers big-endian, written by {@link FrameWriter} and read by {@link FrameReader}. */
class FrameCodecTest
{
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final FrameWriter writer = new FrameWriter(bytes);

    private byte[] written() throws IOException
    {
        writer.flush();
        return bytes.toByteArray();
    }

    private static FrameReader reader(byte[] data)
    {
        return new FrameReader(new ByteArrayInputStream(data));
    }

    private static FrameReader reader(int... values)
    {
        return reader(bytes(values));
    }

    private static byte[] bytes(int... values)
    {
        byte[] result = new byte[values.length];

        for(int i = 0; i < values.length; i++)
            result[i] = (byte) values[i];

        return result;
    }

    private static byte[] payload(FrameReader in)
    {
        ByteBuffer payload = in.payload();
        byte[] copy = new byte[payload.remaining()];
        payload.get(copy);
        return copy;
    }

    // ---- What goes on the wire

    @Test
    void aFrameWithoutPayloadIsFiveBytes() throws IOException
    {
        writer.send(FrameType.PING);

        assertArrayEquals(bytes(4, 0, 0, 0, 0), written());
    }

    @Test
    void theHeartbeatIsTheFiveBytesOfAnEmptyFrame() throws IOException
    {
        writer.heartbeat();

        assertArrayEquals(bytes(7, 0, 0, 0, 0), written());
    }

    @Test
    void aJobIsAcceptedWithAnIdOfEightBytes() throws IOException
    {
        writer.jobAccepted(0x0102030405060708L);

        assertArrayEquals(bytes(0x81, 0, 0, 0, 8, 1, 2, 3, 4, 5, 6, 7, 8), written());
    }

    @Test
    void theOutputOfARankIsItsRankAndTheBytesWithoutACopy() throws IOException
    {
        byte[] data = "xxhello\nxx".getBytes(StandardCharsets.UTF_8);

        writer.rankOutput(258, data, 2, 6);

        assertArrayEquals(bytes(0x82, 0, 0, 0, 10, 0, 0, 1, 2, 'h', 'e', 'l', 'l', 'o', '\n'), written());
    }

    @Test
    void theEndOfARankIsItsRankItsCodeAndTheMillisecondsOfTheJob() throws IOException
    {
        writer.rankExited(3, -2, 0x0000_0001_0000_0002L);

        assertArrayEquals(bytes(0x83, 0, 0, 0, 16, 0, 0, 0, 3, 0xFF, 0xFF, 0xFF, 0xFE, 0, 0, 0, 1, 0, 0, 0, 2), written());
    }

    @Test
    void anErrorIsACodeAndAMessageOfTwoBytesOfLengthInUtf8() throws IOException
    {
        writer.error(ErrorCode.AUTH, "no ñ");

        assertArrayEquals(bytes(0x85, 0, 0, 0, 8, 1, 0, 5, 'n', 'o', ' ', 0xC3, 0xB1), written());
    }

    @Test
    void doneCarriesTheNumberOfJobsThatWereKilled() throws IOException
    {
        writer.done(5);

        assertArrayEquals(bytes(0x88, 0, 0, 0, 4, 0, 0, 0, 5), written());
    }

    @Test
    void anOrderToKillOrCancelCarriesTheIdOfTheJob() throws IOException
    {
        writer.kill(0);
        writer.cancelJob(7);

        assertArrayEquals(bytes(3, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 7), written());
    }

    @Test
    void theListOfJobsIsTheirNumberAndThenEachOne() throws IOException
    {
        writer.jobs(java.util.List.of(new JobInfo(9, 0, 3, 1_700_000_000_000L, "10.0.0.1")));

        ByteBuffer expected = ByteBuffer.allocate(5 + 4 + 8 + 4 + 4 + 8 + 2 + 8);
        expected.put((byte) 0x87).putInt(38).putInt(1).putLong(9).putInt(0).putInt(3).putLong(1_700_000_000_000L).putShort((short) 8)
                .put("10.0.0.1".getBytes(StandardCharsets.US_ASCII));

        assertArrayEquals(expected.array(), written());
    }

    @Test
    void nothingIsSentUntilTheWriterIsFlushed() throws IOException
    {
        writer.heartbeat();

        assertEquals(0, bytes.size(), "frames are buffered: a frame per write would be a packet per line of output");
    }

    // ---- Reading what was written

    @Test
    void whatIsWrittenIsRead() throws IOException
    {
        writer.rankOutput(4, "one\ntwo\n".getBytes(StandardCharsets.UTF_8), 0, 8);
        writer.rankExited(4, 3, 1234);
        writer.send(FrameType.JOB_FINISHED);

        FrameReader in = reader(written());

        assertEquals(FrameType.RANK_OUTPUT, in.next());
        assertEquals(4, in.payload().getInt());
        byte[] text = new byte[in.length() - 4];
        in.payload().get(text);
        assertEquals("one\ntwo\n", new String(text, StandardCharsets.UTF_8));

        assertEquals(FrameType.RANK_EXITED, in.next());
        assertEquals(16, in.length());
        assertEquals(4, in.payload().getInt());
        assertEquals(3, in.payload().getInt());
        assertEquals(1234L, in.payload().getLong());

        assertEquals(FrameType.JOB_FINISHED, in.next());
        assertEquals(0, in.length());
    }

    @Test
    void theLengthIsKnownBeforeThePayloadIsUsedAndThePayloadStartsAtItsBeginning() throws IOException
    {
        writer.jobAccepted(77);
        FrameReader in = reader(written());

        assertEquals(FrameType.JOB_ACCEPTED, in.next());
        assertEquals(8, in.length());
        assertEquals(0, in.payload().position());
        assertEquals(8, in.payload().limit());
        assertEquals(77L, in.payload().getLong());
    }

    @Test
    void theBufferIsReusedFromOneFrameToTheNext() throws IOException
    {
        writer.jobAccepted(1);
        writer.jobAccepted(2);
        FrameReader in = reader(written());

        in.next();
        ByteBuffer first = in.payload();
        in.next();

        assertSame(first, in.payload(), "a frame per line of output must not allocate a buffer per line");
        assertEquals(2L, in.payload().getLong());
    }

    @Test
    void aPayloadAtTheLimitIsAccepted() throws IOException
    {
        byte[] big = new byte[Protocol.MAX_PAYLOAD];
        Arrays.fill(big, (byte) 'x');
        writer.send(FrameType.START_JOB, big);

        FrameReader in = reader(written());

        assertEquals(FrameType.START_JOB, in.next());
        assertEquals(Protocol.MAX_PAYLOAD, in.length());
        assertArrayEquals(big, payload(in));
    }

    @Test
    void theWriterRefusesAPayloadAboveTheLimit()
    {
        assertThrows(IllegalArgumentException.class, () -> writer.send(FrameType.START_JOB, new byte[Protocol.MAX_PAYLOAD + 1]));
    }

    // ---- What a reader does with what it should not get

    @Test
    void aFrameOfAnUnknownTypeIsMalformed()
    {
        ProtocolException e = assertThrows(ProtocolException.class, () -> reader(0x7E, 0, 0, 0, 0).next());

        assertEquals(ErrorCode.MALFORMED, e.code());
        assertTrue(e.getMessage().contains("0x7e") || e.getMessage().contains("126"), e.getMessage());
    }

    @Test
    void aLengthAboveTheLimitIsRefusedBeforeThePayloadIsRead()
    {
        // Only the header is there: a reader that tries to read, or to allocate, the payload fails in another way
        ProtocolException e = assertThrows(ProtocolException.class, () -> reader(4, 0, 0x10, 0, 1).next());

        assertEquals(ErrorCode.TOO_LARGE, e.code());
    }

    @Test
    void aLengthThatIsNegativeAsASignedNumberIsAboveTheLimit()
    {
        ProtocolException e = assertThrows(ProtocolException.class, () -> reader(4, 0xFF, 0xFF, 0xFF, 0xFF).next());

        assertEquals(ErrorCode.TOO_LARGE, e.code());
    }

    @Test
    void aFrameThatHasAPayloadWhereNoneIsExpectedIsMalformed()
    {
        FrameReader in = reader(4, 0, 0, 0, 3, 1, 2, 3);

        ProtocolException e = assertThrows(ProtocolException.class, in::next);

        assertEquals(ErrorCode.MALFORMED, e.code());
    }

    @Test
    void aFrameWhoseLengthIsNotTheOneOfItsTypeIsMalformed()
    {
        // Kill and cancel carry a job id of eight bytes, done a count of four, the end of a rank sixteen
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(3, 0, 0, 0, 4, 0, 0, 0, 0).next()).code());
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(2, 0, 0, 0, 0).next()).code());
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(0x88, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0).next()).code());
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(0x83, 0, 0, 0, 4, 0, 0, 0, 0).next()).code());
        // The output of a rank has at least the rank, an error at least a code and the length of its message
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(0x82, 0, 0, 0, 3, 0, 0, 0).next()).code());
        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> reader(0x85, 0, 0, 0, 2, 1, 0).next()).code());
    }

    @Test
    void aConnectionThatEndsBetweenFramesIsAnEndOfStream()
    {
        assertThrows(EOFException.class, () -> reader().next());
    }

    @Test
    void aConnectionThatEndsInsideAFrameIsAnEndOfStream()
    {
        assertThrows(EOFException.class, () -> reader(0x82, 0, 0, 0, 10, 0, 0).next(), "in the payload");
        assertThrows(EOFException.class, () -> reader(0x82, 0, 0).next(), "in the header");
    }

    @Test
    void theBufferGrowsWithTheLargestFrameAndDoesNotShrink() throws IOException
    {
        writer.send(FrameType.START_JOB, new byte[1000]);
        writer.send(FrameType.PING);
        FrameReader in = reader(written());

        in.next();
        ByteBuffer big = in.payload();
        in.next();

        assertSame(big, in.payload());
        assertTrue(big.capacity() >= 1000);
    }

    @Test
    void anErrorFrameIsReadAsTheRefusalOfTheOtherEnd() throws IOException
    {
        writer.error(ErrorCode.BUSY, "too many connections");
        FrameReader in = reader(written());

        assertEquals(FrameType.ERROR, in.next());
        RefusedException refusal = in.refusal();

        assertEquals(ErrorCode.BUSY, refusal.code());
        assertEquals("too many connections", refusal.getMessage());
    }

    @Test
    void anErrorWithAnUnknownCodeIsStillARefusal() throws IOException
    {
        FrameReader in = reader(0x85, 0, 0, 0, 5, 99, 0, 2, 'o', 'k');

        in.next();
        RefusedException refusal = in.refusal();

        assertEquals(null, refusal.code(), "a code of a later release is not in the table");
        assertEquals(99, refusal.rawCode());
        assertEquals("ok", refusal.getMessage());
    }

    @Test
    void anErrorFrameThatIsTruncatedIsMalformed()
    {
        FrameReader in = reader(0x85, 0, 0, 0, 2, 1, 0);

        assertThrows(ProtocolException.class, () ->
        {
            in.next();
            in.refusal();
        });
    }

    @Test
    void theListOfJobsIsReadBack() throws IOException
    {
        java.util.List<JobInfo> jobs = java.util.List.of(new JobInfo(1, 0, 1, 1_700_000_000_000L, "10.0.0.1"), new JobInfo(2, 2, 5, 42L, "client.example.org"));
        writer.jobs(jobs);
        FrameReader in = reader(written());

        assertEquals(FrameType.JOBS, in.next());

        assertEquals(jobs, in.jobs());
    }

    @Test
    void anEmptyListOfJobsIsFourZeroBytes() throws IOException
    {
        writer.jobs(java.util.List.of());

        assertArrayEquals(bytes(0x87, 0, 0, 0, 4, 0, 0, 0, 0), written());
        FrameReader in = reader(written());
        in.next();
        assertEquals(java.util.List.of(), in.jobs());
    }

    @Test
    void aListThatClaimsMoreJobsThanItHoldsIsMalformedAndDoesNotAllocateThem()
    {
        // 2 billion jobs in four bytes
        FrameReader in = reader(0x87, 0, 0, 0, 4, 0x7F, 0xFF, 0xFF, 0xFF);

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () ->
        {
            in.next();
            in.jobs();
        }).code());
    }

    @Test
    void aListWithBytesLeftOverIsMalformed() throws IOException
    {
        writer.jobs(java.util.List.of(new JobInfo(1, 0, 1, 1, "a")));
        byte[] data = written();
        byte[] longer = Arrays.copyOf(data, data.length + 1);
        longer[4] = (byte) (longer[4] + 1);
        FrameReader in = reader(longer);

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () ->
        {
            in.next();
            in.jobs();
        }).code());
    }

    @Test
    void aNewWriterSaysThatItSentSomethingWhenItWasCreated()
    {
        long before = System.nanoTime();
        FrameWriter fresh = new FrameWriter(new ByteArrayOutputStream());
        long after = System.nanoTime();

        assertTrue(fresh.lastFlushNanos() - before >= 0 && after - fresh.lastFlushNanos() >= 0, "a connection that has just been opened is not due for a heartbeat");
    }

    @Test
    void aFlushRecordsTheTimeAtWhichItSent() throws Exception
    {
        Thread.sleep(20);
        writer.heartbeat();
        long before = System.nanoTime();
        writer.flush();
        long after = System.nanoTime();

        assertTrue(writer.lastFlushNanos() - before >= 0 && after - writer.lastFlushNanos() >= 0, "the time of the flush");
    }

    @Test
    void aFlushThatHasNothingToSendDoesNotCountAsHavingSent() throws Exception
    {
        writer.flush();
        long first = writer.lastFlushNanos();
        Thread.sleep(20);
        writer.flush();

        assertEquals(first, writer.lastFlushNanos(), "a heartbeat is due when nothing has been sent, and a flush of nothing sends nothing");
    }
}
