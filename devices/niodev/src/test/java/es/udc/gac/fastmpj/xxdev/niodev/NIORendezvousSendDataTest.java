package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The data of a rendezvous message is sent in chunks, and the receiver sees the same bytes as with a single write. */
class NIORendezvousSendDataTest
{
    private static final int CHUNK = 64;
    private static final int DST = 1;

    private SocketChannel writer;
    private SocketChannel reader;
    private int savedChunk;
    private ExecutorService threads;

    @BeforeEach
    void connect() throws Exception
    {
        try(ServerSocketChannel server = ServerSocketChannel.open())
        {
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            writer = SocketChannel.open(server.getLocalAddress());
            reader = server.accept();
        }

        NIODevice.myRank = 0;
        NIODevice.writableChannels = new SocketChannel[] {null, writer};
        NIODevice.writeLocks = new Semaphore[] {null, new Semaphore(1)};
        savedChunk = NIODeviceUtil.RNDZV_CHUNK_SIZE;
        NIODeviceUtil.RNDZV_CHUNK_SIZE = CHUNK;
        threads = Executors.newCachedThreadPool();
    }

    @AfterEach
    void close() throws Exception
    {
        threads.shutdownNow();
        NIODeviceUtil.RNDZV_CHUNK_SIZE = savedChunk;
        NIODevice.writableChannels = null;
        NIODevice.writeLocks = null;
        writer.close();
        reader.close();
    }

    /** A message that the receiver read: the fields of the header and the data. */
    private static final class Message
    {
        int type;
        int tag;
        int dataSize;
        int index;
        byte[] data;
    }

    private static void readFully(SocketChannel channel, ByteBuffer buffer) throws IOException
    {
        while(buffer.hasRemaining())
            if(channel.read(buffer) < 0)
                throw new IOException("closed");
    }

    private Future<List<Message>> receive(int messages)
    {
        return threads.submit((Callable<List<Message>>) () ->
        {
            List<Message> list = new ArrayList<>();

            for(int i = 0; i < messages; i++)
            {
                ByteBuffer prefix = ByteBuffer.allocate(NIODeviceUtil.MESSAGE_OVERHEAD);
                readFully(reader, prefix);
                prefix.flip();

                Message message = new Message();
                message.type = prefix.getInt();
                prefix.getInt(); // source rank
                message.tag = prefix.getInt();
                prefix.getInt(); // context
                message.dataSize = prefix.getInt();
                message.index = prefix.getInt();
                prefix.getInt(); // number of objects

                ByteBuffer data = ByteBuffer.allocate(message.dataSize);
                readFully(reader, data);
                message.data = data.array();
                list.add(message);
            }

            return list;
        });
    }

    private static NIOSendRequest request(int tag, Object array, int offset, int count, int datatype)
    {
        int size = count * DeviceUtil.getDatatypeSize(datatype);
        return new NIOSendRequest(0, DST, tag, 5, array, offset, count, datatype, size);
    }

    private static byte[] expected(IntFunction<ByteBuffer> fill, int bytes)
    {
        ByteBuffer buffer = fill.apply(bytes);
        return buffer.array();
    }

    @Test
    void everyPrimitiveTypeArrivesIntact() throws Exception
    {
        final int offset = 3;
        // Counts that end inside a chunk, exactly on a chunk and one element after it, for every size of element
        for(int count : new int[] {1000, 8 * 7, 8 * 8, 8 * 8 + 1, 8 * 9 - 1})
        {
            byte[] bytes = new byte[offset + count];
            int[] ints = new int[offset + count];
            long[] longs = new long[offset + count];
            double[] doubles = new double[offset + count];
            float[] floats = new float[offset + count];
            short[] shorts = new short[offset + count];
            char[] chars = new char[offset + count];
            boolean[] booleans = new boolean[offset + count];

            for(int i = 0; i < offset + count; i++)
            {
                bytes[i] = (byte) (i * 7 + 1);
                ints[i] = i * 100003 - 17;
                longs[i] = i * 1000000007L + 5;
                doubles[i] = i * 1.25 - 3;
                floats[i] = i * 0.5f + 1;
                shorts[i] = (short) (i * 31 + 3);
                chars[i] = (char) (i * 13 + 1);
                booleans[i] = i % 3 == 0;
            }

            Object[][] cases = {
                {DeviceUtil.BYTE_TYPE, bytes, expected(n -> ByteBuffer.wrap(new byte[n]).put(bytes, offset, count), count)},
                {DeviceUtil.INTEGER_TYPE, ints, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putInt(ints[i]); return b; }, count * 4)},
                {DeviceUtil.LONG_TYPE, longs, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putLong(longs[i]); return b; }, count * 8)},
                {DeviceUtil.DOUBLE_TYPE, doubles, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putDouble(doubles[i]); return b; }, count * 8)},
                {DeviceUtil.FLOAT_TYPE, floats, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putFloat(floats[i]); return b; }, count * 4)},
                {DeviceUtil.SHORT_TYPE, shorts, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putShort(shorts[i]); return b; }, count * 2)},
                {DeviceUtil.CHAR_TYPE, chars, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.putChar(chars[i]); return b; }, count * 2)},
                {DeviceUtil.BOOLEAN_TYPE, booleans, expected(n -> { ByteBuffer b = ByteBuffer.wrap(new byte[n]); for(int i = offset; i < offset + count; i++) b.put((byte) (booleans[i] ? 1 : 0)); return b; }, count)},
            };

            for(Object[] c : cases)
            {
                Future<List<Message>> received = receive(1);
                NIOSendRequest request = request(9, c[1], offset, count, (Integer) c[0]);

                NIODeviceUtil.sendRendezvousData(request, 42);

                Message message = received.get(20, TimeUnit.SECONDS).get(0);
                String what = "datatype " + c[0] + ", count " + count;
                assertEquals(NIODeviceUtil.RNDZV_DATA, message.type, what);
                assertEquals(9, message.tag, what);
                assertEquals(42, message.index, what);
                assertEquals(((byte[]) c[2]).length, message.dataSize, what);
                assertArrayEquals((byte[]) c[2], message.data, what);
                assertTrue(request.isCompleted(), what);
            }
        }
    }

    @Test
    void serializedObjectsAreSentAsBytes() throws Exception
    {
        byte[] serialized = new byte[CHUNK * 5 + 3];
        for(int i = 0; i < serialized.length; i++)
            serialized[i] = (byte) (i * 11 + 2);

        NIOSendRequest request = new NIOSendRequest(0, DST, 4, 5, new Object[1], 0, 1, DeviceUtil.OBJECT_TYPE, serialized.length);
        request.setSerializedBuffer(serialized);
        Future<List<Message>> received = receive(1);

        NIODeviceUtil.sendRendezvousData(request, 7);

        assertArrayEquals(serialized, received.get(20, TimeUnit.SECONDS).get(0).data);
    }

    /** Two sends to the same channel at the same time: each message must arrive whole, not mixed with the chunks of the other. */
    @Test
    void sendsToTheSameChannelAreNotInterleaved() throws Exception
    {
        final int count = CHUNK * 200;
        byte[] first = new byte[count];
        byte[] second = new byte[count];
        java.util.Arrays.fill(first, (byte) 0x11);
        java.util.Arrays.fill(second, (byte) 0x22);

        Future<List<Message>> received = receive(2);
        Future<?> a = threads.submit(() -> NIODeviceUtil.sendRendezvousData(request(1, first, 0, count, DeviceUtil.BYTE_TYPE), 1));
        Future<?> b = threads.submit(() -> NIODeviceUtil.sendRendezvousData(request(2, second, 0, count, DeviceUtil.BYTE_TYPE), 2));
        a.get(30, TimeUnit.SECONDS);
        b.get(30, TimeUnit.SECONDS);

        for(Message message : received.get(30, TimeUnit.SECONDS))
        {
            byte expectedByte = message.tag == 1 ? (byte) 0x11 : (byte) 0x22;
            for(int i = 0; i < message.data.length; i++)
                if(message.data[i] != expectedByte)
                    throw new AssertionError("message with tag " + message.tag + " has a byte of the other one at " + i);
        }
    }
}
