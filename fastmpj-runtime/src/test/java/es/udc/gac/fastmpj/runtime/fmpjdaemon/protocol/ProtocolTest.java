package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The numbers of the protocol are written here a second time, from the specification: a change in the table that
 * makes a daemon and a client of different releases misunderstand each other has to break a test.
 */
class ProtocolTest
{
    @Test
    void theConstantsAreThoseOfTheSpecification()
    {
        assertEquals(1, Protocol.VERSION);
        assertEquals(1 << 20, Protocol.MAX_PAYLOAD);
        assertEquals(16, Protocol.NONCE_LENGTH);
        assertEquals(32, Protocol.PROOF_LENGTH);
        assertEquals(32, Protocol.SECRET_LENGTH);
        assertEquals("FMPC", new String(Protocol.CLIENT_MAGIC, StandardCharsets.US_ASCII));
        assertEquals("FMPD", new String(Protocol.DAEMON_MAGIC, StandardCharsets.US_ASCII));
    }

    @Test
    void theFramesOfTheClientHaveTheCodesOfTheSpecification()
    {
        assertEquals(1, FrameType.START_JOB.code());
        assertEquals(2, FrameType.CANCEL_JOB.code());
        assertEquals(3, FrameType.KILL.code());
        assertEquals(4, FrameType.PING.code());
        assertEquals(5, FrameType.STOP.code());
        assertEquals(6, FrameType.LIST_JOBS.code());
        assertEquals(7, FrameType.HEARTBEAT.code());
    }

    @Test
    void theFramesOfTheDaemonHaveTheCodesOfTheSpecification()
    {
        assertEquals(0x81, FrameType.JOB_ACCEPTED.code());
        assertEquals(0x82, FrameType.RANK_OUTPUT.code());
        assertEquals(0x83, FrameType.RANK_EXITED.code());
        assertEquals(0x84, FrameType.JOB_FINISHED.code());
        assertEquals(0x85, FrameType.ERROR.code());
        assertEquals(0x86, FrameType.PONG.code());
        assertEquals(0x87, FrameType.JOBS.code());
        assertEquals(0x88, FrameType.DONE.code());
    }

    @Test
    void theErrorsHaveTheCodesOfTheSpecification()
    {
        assertEquals(1, ErrorCode.AUTH.code());
        assertEquals(2, ErrorCode.VERSION.code());
        assertEquals(3, ErrorCode.BUSY.code());
        assertEquals(4, ErrorCode.MALFORMED.code());
        assertEquals(5, ErrorCode.TOO_LARGE.code());
        assertEquals(6, ErrorCode.UNSUPPORTED.code());
        assertEquals(7, ErrorCode.TIMEOUT.code());
    }

    @Test
    void everyCodeIsFoundAgainAndNoCodeIsUsedTwice()
    {
        Set<Integer> frames = new HashSet<>();

        for(FrameType type : FrameType.values())
        {
            assertTrue(frames.add(type.code()), "code used twice: " + type);
            assertEquals(type, FrameType.of(type.code()));
        }

        Set<Integer> errors = new HashSet<>();

        for(ErrorCode code : ErrorCode.values())
        {
            assertTrue(errors.add(code.code()), "code used twice: " + code);
            assertEquals(code, ErrorCode.of(code.code()));
        }
    }

    @Test
    void aCodeThatIsNotInTheTableIsUnknown()
    {
        assertNull(FrameType.of(0));
        assertNull(FrameType.of(0x7E));
        assertNull(FrameType.of(0xFF));
        assertNull(FrameType.of(-1));
        assertNull(ErrorCode.of(0));
        assertNull(ErrorCode.of(8));
        assertNull(ErrorCode.of(255));
    }

    @Test
    void theHeartbeatIsTheOnlyFrameThatBothSidesSend()
    {
        for(FrameType type : FrameType.values())
            assertEquals(type == FrameType.HEARTBEAT, type.fromClient() && type.fromDaemon(), type.toString());

        assertTrue(FrameType.PING.fromClient());
        assertFalse(FrameType.PING.fromDaemon());
        assertTrue(FrameType.PONG.fromDaemon());
        assertFalse(FrameType.PONG.fromClient());
    }
}
