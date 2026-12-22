package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import es.udc.gac.fastmpj.runtime.JobSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What travels in a {@code StartJob} frame: the job, the ranks that this daemon starts and the machine of every rank. All
 * integers are four bytes, a string is its length in bytes (-1 for null) and its UTF-8, a list is its count and its items.
 * The tests read what comes from the network with care: anything that does not fit is {@code MALFORMED}, and never another
 * exception, a huge allocation or an endless loop.
 */
class StartJobCodecTest
{
    private static JobSpec.Builder minimal()
    {
        return JobSpec.builder().className("A").wdir("/w");
    }

    private static JobSpec full()
    {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("TOKEN", "a=b=c");
        env.put("\u00e1rbol", "\u00f1and\u00fa \u20ac");
        env.put("EMPTY", "");

        return JobSpec.builder().nprocs(7).psl(65536).devicePort(31000).device("niodev").wdir("/home/u\u00f1/work dir").jarName("app.jar")
                .className("pkg.Main").userClasspath("/a:/b").cpuBinding(1).displayBinding(true).tagOutput(true)
                .jvmArgs(List.of("-Xmx1g", "-Dx=\u00e9")).appArgs(List.of("one", "", "tw\u00f6 words")).env(env).build();
    }

    private static byte[] encode(JobSpec spec)
    {
        return StartJobCodec.encode(spec, new int[] {0, 1}, List.of("n1", "n1", "n2"));
    }

    private static StartJob decode(byte[] bytes) throws ProtocolException
    {
        return StartJobCodec.decode(ByteBuffer.wrap(bytes));
    }

    private static void assertSameJob(JobSpec expected, JobSpec actual)
    {
        assertEquals(expected.nprocs(), actual.nprocs());
        assertEquals(expected.psl(), actual.psl());
        assertEquals(expected.devicePort(), actual.devicePort());
        assertEquals(expected.device(), actual.device());
        assertEquals(expected.wdir(), actual.wdir());
        assertEquals(expected.jarName(), actual.jarName());
        assertEquals(expected.className(), actual.className());
        assertEquals(expected.userClasspath(), actual.userClasspath());
        assertEquals(expected.cpuBinding(), actual.cpuBinding());
        assertEquals(expected.displayBinding(), actual.displayBinding());
        assertEquals(expected.tagOutput(), actual.tagOutput());
        assertEquals(expected.jvmArgs(), actual.jvmArgs());
        assertEquals(expected.appArgs(), actual.appArgs());
        assertEquals(expected.env(), actual.env());
    }

    // ---- What is sent

    @Test
    void everyFieldOfTheJobIsRead() throws ProtocolException
    {
        JobSpec spec = full();

        StartJob job = decode(encode(spec));

        assertSameJob(spec, job.spec());
        assertArrayEquals(new int[] {0, 1}, job.ranks());
        assertEquals(List.of("n1", "n1", "n2"), job.hosts());
    }

    @Test
    void aJobWithOnlyTheDefaultsAndNothingOptionalIsRead() throws ProtocolException
    {
        JobSpec spec = minimal().build();

        JobSpec read = decode(encode(spec)).spec();

        assertSameJob(spec, read);
        assertNull(read.jarName());
        assertNull(read.userClasspath());
        assertTrue(read.env().isEmpty());
    }

    @Test
    void aJobThatRunsAJarWithItsMainClassIsRead() throws ProtocolException
    {
        JobSpec spec = JobSpec.builder().jarName("/x/app.jar").className("pkg.Main").build();

        assertSameJob(spec, decode(encode(spec)).spec());
    }

    @Test
    void textsOfAnySizeThatFitInTheFrameAreRead() throws ProtocolException
    {
        String big = "x".repeat(300_000);
        JobSpec spec = minimal().appArgs(List.of(big)).env(Map.of("BIG", big)).build();

        StartJob job = decode(encode(spec));

        assertEquals(big, job.spec().appArgs().get(0));
        assertEquals(big, job.spec().env().get("BIG"));
    }

    @Test
    void theBytesDoNotDependOnTheOrderOfTheEnvironment()
    {
        // "Aa", "BB", "AaAa"... have the same hash code: in a hash map they are kept in the order in which they were put
        String[] names = {"Aa", "BB", "AaAa", "BBBB", "AaBB", "BBAa"};
        byte[] first = null;

        for(int shift = 0; shift < names.length; shift++)
        {
            for(boolean reverse : new boolean[] {false, true})
            {
                Map<String, String> env = new LinkedHashMap<>();

                for(int i = 0; i < names.length; i++)
                {
                    String name = names[reverse ? (names.length - 1 - i + shift) % names.length : (i + shift) % names.length];
                    env.put(name, "v" + name);
                }

                byte[] bytes = encode(minimal().env(env).build());

                if(first == null)
                    first = bytes;
                else
                    assertArrayEquals(first, bytes, "a job is described by one sequence of bytes, whatever the order of its environment");
            }
        }
    }

    @Test
    void theFieldsAreInTheOrderOfTheSpecification()
    {
        byte[] bytes = StartJobCodec.encode(minimal().nprocs(2).psl(3).devicePort(4).device("niodev").cpuBinding(1).displayBinding(true).tagOutput(false)
                .jvmArgs(List.of("-j")).appArgs(List.of("a")).env(Map.of("K", "V")).build(), new int[] {9}, List.of("h"));

        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        int[] numbers = {2, 3, 4};

        for(int n : numbers)
            expected.writeBytes(ByteBuffer.allocate(4).putInt(n).array());

        string(expected, "niodev");
        string(expected, "/w");
        string(expected, null);
        string(expected, "A");
        string(expected, null);
        expected.writeBytes(ByteBuffer.allocate(4).putInt(1).array());
        expected.write(1);
        list(expected, "-j");
        list(expected, "a");
        expected.writeBytes(ByteBuffer.allocate(4).putInt(1).array());
        string(expected, "K");
        string(expected, "V");
        expected.writeBytes(ByteBuffer.allocate(8).putInt(1).putInt(9).array());
        list(expected, "h");

        assertArrayEquals(expected.toByteArray(), bytes);
    }

    private static void string(ByteArrayOutputStream out, String text)
    {
        byte[] bytes = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        out.writeBytes(ByteBuffer.allocate(4).putInt(text == null ? -1 : bytes.length).array());
        out.writeBytes(bytes);
    }

    private static void list(ByteArrayOutputStream out, String... items)
    {
        out.writeBytes(ByteBuffer.allocate(4).putInt(items.length).array());

        for(String item : items)
            string(out, item);
    }

    @Test
    void aJobThatDoesNotFitInAFrameCannotBeEncoded()
    {
        JobSpec spec = minimal().appArgs(List.of("x".repeat(Protocol.MAX_PAYLOAD))).build();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> encode(spec));

        assertTrue(e.getMessage().contains("too large"), e.getMessage());
    }

    @Test
    void theValuesOfTheEnvironmentAreNotInTheDescriptionOfTheJob() throws ProtocolException
    {
        StartJob job = decode(encode(full()));

        assertFalse(job.toString().contains("a=b=c"), job.toString());
        assertFalse(job.spec().toString().contains("a=b=c"), job.spec().toString());
    }

    // ---- What is received

    @Test
    void everyPrefixOfAJobIsMalformed() throws ProtocolException
    {
        byte[] bytes = encode(full());

        for(int length = 0; length < bytes.length; length++)
        {
            byte[] prefix = Arrays.copyOf(bytes, length);
            ProtocolException e = assertThrows(ProtocolException.class, () -> decode(prefix), "a prefix of " + prefix.length + " of " + bytes.length + " bytes was accepted");
            assertEquals(ErrorCode.MALFORMED, e.code());
        }
    }

    @Test
    void bytesAfterTheJobAreMalformed() throws ProtocolException
    {
        byte[] bytes = Arrays.copyOf(encode(full()), encode(full()).length + 1);

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bytes)).code());
    }

    @Test
    void aTextThatClaimsMoreBytesThanThereAreIsMalformedAndIsNotAllocated()
    {
        // nprocs psl port, then the device with a length of 2 billion
        byte[] bytes = ByteBuffer.allocate(16).putInt(1).putInt(1).putInt(1).putInt(Integer.MAX_VALUE).array();

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bytes)).code());
    }

    @Test
    void aNegativeLengthThatIsNotNullIsMalformed()
    {
        byte[] bytes = ByteBuffer.allocate(16).putInt(1).putInt(1).putInt(1).putInt(-2).array();

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bytes)).code());
    }

    @Test
    void aTextThatIsNotUtf8IsMalformed() throws ProtocolException
    {
        byte[] good = encode(minimal().device("niodev").build());
        int at = indexOf(good, "niodev".getBytes(StandardCharsets.US_ASCII));
        byte[] bad = good.clone();
        // 0xC3 needs a continuation byte and 0x28 is not one
        bad[at] = (byte) 0xC3;
        bad[at + 1] = 0x28;

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bad)).code());
    }

    @Test
    void aListThatClaimsMoreItemsThanThereAreIsMalformedAndIsNotAllocated() throws ProtocolException
    {
        byte[] good = encode(minimal().jvmArgs(List.of("-j")).build());
        int at = indexOf(good, ByteBuffer.allocate(8).putInt(1).putInt(2).array());
        byte[] bad = good.clone();
        ByteBuffer.wrap(bad).putInt(at, Integer.MAX_VALUE);

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bad)).code());
    }

    @Test
    void aJobWithoutApplicationIsMalformed() throws ProtocolException
    {
        byte[] good = encode(minimal().build());
        int at = indexOf(good, ByteBuffer.allocate(5).putInt(1).put((byte) 'A').array());
        byte[] bad = good.clone();
        ByteBuffer.wrap(bad).putInt(at, -1);
        // The class is now null, and the jar was null already
        byte[] shorter = new byte[bad.length - 1];
        System.arraycopy(bad, 0, shorter, 0, at + 4);
        System.arraycopy(bad, at + 5, shorter, at + 4, bad.length - at - 5);

        ProtocolException e = assertThrows(ProtocolException.class, () -> decode(shorter));

        assertEquals(ErrorCode.MALFORMED, e.code());
        assertTrue(e.getMessage().contains("application"), e.getMessage());
    }

    @Test
    void aDeviceThatIsNullIsMalformed() throws ProtocolException
    {
        byte[] good = encode(minimal().device("d").build());
        int at = indexOf(good, ByteBuffer.allocate(5).putInt(1).put((byte) 'd').array());
        byte[] bad = new byte[good.length - 1];
        System.arraycopy(good, 0, bad, 0, at);
        ByteBuffer.wrap(bad).putInt(at, -1);
        System.arraycopy(good, at + 5, bad, at + 4, good.length - at - 5);

        assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bad)).code());
    }

    @Test
    void flagsThatThisVersionDoesNotKnowAreMalformed() throws ProtocolException
    {
        byte[] off = encode(minimal().displayBinding(false).build());
        byte[] on = encode(minimal().displayBinding(true).build());
        int at = 0;

        while(off[at] == on[at])
            at++;

        for(int unknown : new int[] {4, 8, 0x80, 0xFF})
        {
            byte[] bad = off.clone();
            bad[at] = (byte) unknown;

            assertEquals(ErrorCode.MALFORMED, assertThrows(ProtocolException.class, () -> decode(bad)).code(), "flags " + unknown);
        }
    }

    @Test
    void aCpuBindingPolicyThatDoesNotExistIsMalformedBecauseItWouldBreakTheLogAndTheStarter() throws ProtocolException
    {
        byte[] none = encode(minimal().cpuBinding(0).build());
        byte[] core = encode(minimal().cpuBinding(1).build());
        int at = 0;

        // The policy is an integer of four bytes and the two differ in the last of them
        while(none[at] == core[at])
            at++;

        for(int policy : new int[] {2, 3, 255})
        {
            byte[] bad = none.clone();
            bad[at] = (byte) policy;

            ProtocolException e = assertThrows(ProtocolException.class, () -> decode(bad), "policy " + policy);

            assertEquals(ErrorCode.MALFORMED, e.code());
            assertTrue(e.getMessage().contains("CPU binding"), e.getMessage());
        }
    }

    @Test
    void whateverTheBytesAreOnlyAProtocolExceptionComesOut()
    {
        byte[] good = encode(full());
        Random random = new Random(20261020);

        // One or a few bytes of a valid job changed: it can still be a job, or it is malformed, and nothing else may happen
        for(int i = 0; i < 20_000; i++)
        {
            byte[] bytes = good.clone();

            for(int changes = 1 + random.nextInt(3); changes > 0; changes--)
                bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);

            try
            {
                decode(bytes);
            }
            catch(ProtocolException e)
            {
                assertEquals(ErrorCode.MALFORMED, e.code());
            }
        }

        // And bytes that are not a job at all
        for(int i = 0; i < 20_000; i++)
        {
            byte[] bytes = new byte[random.nextInt(200)];
            random.nextBytes(bytes);

            try
            {
                decode(bytes);
            }
            catch(ProtocolException e)
            {
                assertEquals(ErrorCode.MALFORMED, e.code());
            }
        }
    }

    private static int indexOf(byte[] data, byte[] pattern)
    {
        outer:
        for(int i = 0; i + pattern.length <= data.length; i++)
        {
            for(int j = 0; j < pattern.length; j++)
            {
                if(data[i + j] != pattern[j])
                    continue outer;
            }

            return i;
        }

        throw new AssertionError("pattern not found");
    }
}
