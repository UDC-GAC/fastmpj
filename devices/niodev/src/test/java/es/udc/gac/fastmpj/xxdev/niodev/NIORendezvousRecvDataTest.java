package es.udc.gac.fastmpj.xxdev.niodev;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import es.udc.gac.fastmpj.xxdev.DeviceUtil;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The data of a rendezvous message is read in chunks and copied to the array of the user as it arrives. */
class NIORendezvousRecvDataTest
{
    private static final int CHUNK = 64;
    private static final int SRC = 0;
    private static final int OFFSET = 3;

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

        reader.configureBlocking(false);
        NIODevice.myRank = 1;
        NIODevice.readLocks = new Semaphore[] {new Semaphore(1), null};
        savedChunk = NIODeviceUtil.RNDZV_CHUNK_SIZE;
        NIODeviceUtil.RNDZV_CHUNK_SIZE = CHUNK;
        threads = Executors.newCachedThreadPool();
    }

    @AfterEach
    void close() throws Exception
    {
        threads.shutdownNow();
        NIODeviceUtil.RNDZV_CHUNK_SIZE = savedChunk;
        NIODevice.readLocks = null;
        writer.close();
        reader.close();
    }

    /** Writes the bytes in pieces of different sizes, as a network delivers them. */
    private Future<?> writeInPieces(byte[] bytes)
    {
        return threads.submit(() ->
        {
            Random random = new Random(bytes.length);
            ByteBuffer buffer = ByteBuffer.wrap(bytes);

            while(buffer.hasRemaining())
            {
                buffer.limit(Math.min(bytes.length, buffer.position() + 1 + random.nextInt(150)));
                while(buffer.hasRemaining())
                    writer.write(buffer);
                buffer.limit(bytes.length);
                Thread.yield();
            }

            return null;
        });
    }

    private static NIORecvRequest request(Object array, int count, int datatype, int incomingBytes)
    {
        return new NIORecvRequest(SRC, 1, 9, 5, array, OFFSET, count, datatype, incomingBytes);
    }

    @Test
    void everyPrimitiveTypeIsCopiedToTheArray() throws Exception
    {
        // Counts that end inside a chunk, exactly on a chunk and one element after it, for every size of element
        for(int count : new int[] {1000, 8 * 7, 8 * 8, 8 * 8 + 1, 8 * 9 - 1})
        {
            for(int datatype : new int[] {DeviceUtil.BYTE_TYPE, DeviceUtil.INTEGER_TYPE, DeviceUtil.LONG_TYPE, DeviceUtil.DOUBLE_TYPE, DeviceUtil.FLOAT_TYPE,
                    DeviceUtil.SHORT_TYPE, DeviceUtil.CHAR_TYPE, DeviceUtil.BOOLEAN_TYPE})
            {
                Object source = filled(datatype, count);
                Object destination = filled(datatype, OFFSET + count + 5);
                Object untouched = copyOf(destination);
                byte[] wire = encode(source, datatype);
                NIORecvRequest request = request(destination, count, datatype, wire.length);

                Future<?> sent = writeInPieces(wire);
                NIODeviceUtil.recvRendezvousData(request, reader);
                sent.get(20, TimeUnit.SECONDS);

                String what = "datatype " + datatype + ", count " + count;
                assertNotNull(request.itest(), what);
                assertEquals(count, request.getCount(), what);
                for(int i = 0; i < count; i++)
                    assertEquals(element(source, i), element(destination, OFFSET + i), what + ", element " + i);
                for(int i = 0; i < OFFSET + count + 5; i++)
                    if(i < OFFSET || i >= OFFSET + count)
                        assertEquals(element(untouched, i), element(destination, i), what + ", element " + i + " is outside the receive");
            }
        }
    }

    /** The elements that do not fit are read and dropped: the next message of the channel must start where it does. */
    @Test
    void aTruncatedMessageLeavesTheStreamAligned() throws Exception
    {
        final int elements = 1000;
        final int room = 100;
        int[] source = (int[]) filled(DeviceUtil.INTEGER_TYPE, elements);
        int[] destination = new int[OFFSET + room + 5];
        Arrays.fill(destination, -1);

        byte[] wire = encode(source, DeviceUtil.INTEGER_TYPE);
        byte[] withNext = Arrays.copyOf(wire, wire.length + 4);
        ByteBuffer.wrap(withNext).putInt(wire.length, 0x7E7E7E7E);
        NIORecvRequest request = request(destination, room, DeviceUtil.INTEGER_TYPE, wire.length);

        Future<?> sent = writeInPieces(withNext);
        NIODeviceUtil.recvRendezvousData(request, reader);

        assertThrows(XxDevTruncateException.class, request::iwait);
        assertEquals(room, request.getCount());
        for(int i = 0; i < room; i++)
            assertEquals(source[i], destination[OFFSET + i], "element " + i);
        assertEquals(-1, destination[OFFSET + room], "nothing is written after the room of the receive");

        ByteBuffer next = ByteBuffer.allocate(4);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while(next.hasRemaining() && System.nanoTime() < deadline)
            reader.read(next);
        sent.get(20, TimeUnit.SECONDS);

        assertEquals(0x7E7E7E7E, next.flip().getInt(), "the next four bytes of the stream are what comes after the message");
    }

    @Test
    void serializedObjectsAreDeserialized() throws Exception
    {
        Object[] source = {"hello", Integer.valueOf(42), new int[] {1, 2, 3}, "a longer string to make the message more than a few bytes"};
        byte[] wire = DeviceUtil.Serialize(source, 0, source.length);
        Object[] destination = new Object[OFFSET + source.length];
        NIORecvRequest request = new NIORecvRequest(SRC, 1, 9, 5, destination, OFFSET, source.length, DeviceUtil.OBJECT_TYPE, wire.length);

        Future<?> sent = writeInPieces(wire);
        NIODeviceUtil.recvRendezvousData(request, reader);
        sent.get(20, TimeUnit.SECONDS);

        assertNotNull(request.itest());
        assertEquals("hello", destination[OFFSET]);
        assertEquals(42, destination[OFFSET + 1]);
        assertArrayEquals(new int[] {1, 2, 3}, (int[]) destination[OFFSET + 2]);
        assertTrue(((String) destination[OFFSET + 3]).startsWith("a longer"));
    }

    // ---- values of every type: what is sent, as it goes on the wire, and the array that receives it

    private static Object filled(int datatype, int length)
    {
        switch(datatype)
        {
            case DeviceUtil.BYTE_TYPE: { byte[] a = new byte[length]; for(int i = 0; i < length; i++) a[i] = (byte) (i * 7 + 1); return a; }
            case DeviceUtil.INTEGER_TYPE: { int[] a = new int[length]; for(int i = 0; i < length; i++) a[i] = i * 100003 - 17; return a; }
            case DeviceUtil.LONG_TYPE: { long[] a = new long[length]; for(int i = 0; i < length; i++) a[i] = i * 1000000007L + 5; return a; }
            case DeviceUtil.DOUBLE_TYPE: { double[] a = new double[length]; for(int i = 0; i < length; i++) a[i] = i * 1.25 - 3; return a; }
            case DeviceUtil.FLOAT_TYPE: { float[] a = new float[length]; for(int i = 0; i < length; i++) a[i] = i * 0.5f + 1; return a; }
            case DeviceUtil.SHORT_TYPE: { short[] a = new short[length]; for(int i = 0; i < length; i++) a[i] = (short) (i * 31 + 3); return a; }
            case DeviceUtil.CHAR_TYPE: { char[] a = new char[length]; for(int i = 0; i < length; i++) a[i] = (char) (i * 13 + 1); return a; }
            default: { boolean[] a = new boolean[length]; for(int i = 0; i < length; i++) a[i] = i % 3 == 0; return a; }
        }
    }

    private static Object copyOf(Object array)
    {
        if(array instanceof byte[]) return ((byte[]) array).clone();
        if(array instanceof int[]) return ((int[]) array).clone();
        if(array instanceof long[]) return ((long[]) array).clone();
        if(array instanceof double[]) return ((double[]) array).clone();
        if(array instanceof float[]) return ((float[]) array).clone();
        if(array instanceof short[]) return ((short[]) array).clone();
        if(array instanceof char[]) return ((char[]) array).clone();
        return ((boolean[]) array).clone();
    }

    private static Object element(Object array, int i)
    {
        if(array instanceof byte[]) return ((byte[]) array)[i];
        if(array instanceof int[]) return ((int[]) array)[i];
        if(array instanceof long[]) return ((long[]) array)[i];
        if(array instanceof double[]) return ((double[]) array)[i];
        if(array instanceof float[]) return ((float[]) array)[i];
        if(array instanceof short[]) return ((short[]) array)[i];
        if(array instanceof char[]) return ((char[]) array)[i];
        return ((boolean[]) array)[i];
    }

    private static byte[] encode(Object array, int datatype)
    {
        int length = java.lang.reflect.Array.getLength(array);
        ByteBuffer b = ByteBuffer.allocate(length * DeviceUtil.getDatatypeSize(datatype));

        for(int i = 0; i < length; i++)
        {
            switch(datatype)
            {
                case DeviceUtil.BYTE_TYPE: b.put(((byte[]) array)[i]); break;
                case DeviceUtil.INTEGER_TYPE: b.putInt(((int[]) array)[i]); break;
                case DeviceUtil.LONG_TYPE: b.putLong(((long[]) array)[i]); break;
                case DeviceUtil.DOUBLE_TYPE: b.putDouble(((double[]) array)[i]); break;
                case DeviceUtil.FLOAT_TYPE: b.putFloat(((float[]) array)[i]); break;
                case DeviceUtil.SHORT_TYPE: b.putShort(((short[]) array)[i]); break;
                case DeviceUtil.CHAR_TYPE: b.putChar(((char[]) array)[i]); break;
                default: b.put((byte) (((boolean[]) array)[i] ? 1 : 0)); break;
            }
        }

        return b.array();
    }
}
