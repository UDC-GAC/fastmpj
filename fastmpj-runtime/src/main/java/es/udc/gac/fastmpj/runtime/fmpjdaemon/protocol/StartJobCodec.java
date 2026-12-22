package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;

/**
 * The payload of a {@code StartJob} frame. Integers are four bytes; a string is its length in bytes (-1 for none) and its
 * UTF-8; a list is its count and its items. In this order: number of processes, protocol switch limit, device port, device,
 * working directory, jar, main class, user class path, CPU binding, a byte of flags (1 = display binding, 2 = tag output),
 * JVM arguments, application arguments, the environment (count, then name and value of each, by name), the ranks that the
 * daemon starts, and the machine of every rank.
 *
 * <p>What is read comes from the network: a count or a length that does not fit in what is left is refused before anything
 * is allocated for it, and whatever else is wrong is a {@link ProtocolException} with {@link ErrorCode#MALFORMED}.
 */
public final class StartJobCodec
{
    private static final int FLAG_DISPLAY_BINDING = 1;
    private static final int FLAG_TAG_OUTPUT = 2;

    private StartJobCodec()
    {}

    public static byte[] encode(JobSpec spec, int[] ranks, List<String> hosts)
    {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);

        try(DataOutputStream out = new DataOutputStream(bytes))
        {
            out.writeInt(spec.nprocs());
            out.writeInt(spec.psl());
            out.writeInt(spec.devicePort());
            writeString(out, spec.device());
            writeString(out, spec.wdir());
            writeString(out, spec.jarName());
            writeString(out, spec.className());
            writeString(out, spec.userClasspath());
            out.writeInt(spec.cpuBinding());
            out.writeByte((spec.displayBinding() ? FLAG_DISPLAY_BINDING : 0) | (spec.tagOutput() ? FLAG_TAG_OUTPUT : 0));
            writeList(out, spec.jvmArgs());
            writeList(out, spec.appArgs());

            // By name, so that a job is always the same bytes
            Map<String, String> env = new TreeMap<>(spec.env());
            out.writeInt(env.size());

            for(Map.Entry<String, String> variable : env.entrySet())
            {
                writeString(out, variable.getKey());
                writeString(out, variable.getValue());
            }

            out.writeInt(ranks.length);

            for(int rank : ranks)
                out.writeInt(rank);

            writeList(out, hosts);
        }
        catch(IOException e)
        {
            // the stream writes to memory
            throw new IllegalStateException(e);
        }

        if(bytes.size() > Protocol.MAX_PAYLOAD)
            throw new IllegalArgumentException("the job is too large to be sent: " + bytes.size() + " bytes, the limit is " + Protocol.MAX_PAYLOAD);

        return bytes.toByteArray();
    }

    public static StartJob decode(ByteBuffer payload) throws ProtocolException
    {
        try
        {
            JobSpec.Builder spec = JobSpec.builder();
            spec.nprocs(payload.getInt());
            spec.psl(payload.getInt());
            spec.devicePort(payload.getInt());
            spec.device(readString(payload, false, "device"));
            spec.wdir(readString(payload, true, "working directory"));
            spec.jarName(readString(payload, true, "jar"));
            spec.className(readString(payload, true, "class"));
            spec.userClasspath(readString(payload, true, "class path"));

            // Any other value makes JobSpec.toString, and so the log and the starter, throw
            int cpuBinding = payload.getInt();

            if(cpuBinding != FMPJRuntimeUtil.CPU_BINDING_NONE && cpuBinding != FMPJRuntimeUtil.CPU_BINDING_CORE)
                throw malformed("the CPU binding policy " + cpuBinding + " does not exist");

            spec.cpuBinding(cpuBinding);

            int flags = payload.get() & 0xFF;

            if((flags & ~(FLAG_DISPLAY_BINDING | FLAG_TAG_OUTPUT)) != 0)
                throw malformed("the flags 0x" + Integer.toHexString(flags) + " are not known in this version of the protocol");

            spec.displayBinding((flags & FLAG_DISPLAY_BINDING) != 0);
            spec.tagOutput((flags & FLAG_TAG_OUTPUT) != 0);
            spec.jvmArgs(readList(payload, "JVM arguments"));
            spec.appArgs(readList(payload, "application arguments"));

            int variables = count(payload, 8, "environment");
            Map<String, String> env = new HashMap<>();

            for(int i = 0; i < variables; i++)
                env.put(readString(payload, false, "variable"), readString(payload, false, "value"));

            spec.env(env);

            int[] ranks = new int[count(payload, 4, "ranks")];

            for(int i = 0; i < ranks.length; i++)
                ranks[i] = payload.getInt();

            List<String> hosts = readList(payload, "hosts");

            if(payload.hasRemaining())
                throw malformed("the job has " + payload.remaining() + " bytes after its last field");

            return new StartJob(spec.build(), ranks, hosts);
        }
        catch(BufferUnderflowException e)
        {
            throw malformed("the job ends before its last field");
        }
        catch(IllegalStateException e)
        {
            // The builder refuses a job without a class or a jar
            throw malformed("the job has no application: it needs a class or a jar");
        }
    }

    private static void writeString(DataOutputStream out, String text) throws IOException
    {
        if(text == null)
        {
            out.writeInt(-1);
            return;
        }

        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void writeList(DataOutputStream out, List<String> items) throws IOException
    {
        out.writeInt(items.size());

        for(String item : items)
            writeString(out, item);
    }

    private static String readString(ByteBuffer in, boolean nullable, String what) throws ProtocolException
    {
        int length = in.getInt();

        if(length == -1 && nullable)
            return null;

        if(length < 0 || length > in.remaining())
            throw malformed("the " + what + " claims " + length + " bytes and there are " + in.remaining());

        ByteBuffer text = in.slice();
        text.limit(length);
        in.position(in.position() + length);

        try
        {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(text).toString();
        }
        catch(CharacterCodingException e)
        {
            throw malformed("the " + what + " is not valid UTF-8");
        }
    }

    private static List<String> readList(ByteBuffer in, String what) throws ProtocolException
    {
        int count = count(in, 4, what);
        List<String> items = new ArrayList<>(count);

        for(int i = 0; i < count; i++)
            items.add(readString(in, false, what));

        return items;
    }

    /** A count that cannot fit in the rest of the payload, given the least that an item takes, is refused before it is used. */
    private static int count(ByteBuffer in, int itemSize, String what) throws ProtocolException
    {
        int count = in.getInt();

        if(count < 0 || (long) count * itemSize > in.remaining())
            throw malformed("the " + what + " claim " + count + " items and there are only " + in.remaining() + " bytes left");

        return count;
    }

    private static ProtocolException malformed(String message)
    {
        return new ProtocolException(ErrorCode.MALFORMED, message);
    }
}
