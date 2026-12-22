package es.udc.gac.fastmpj.xxdev.niodev;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;

import es.udc.gac.fastmpj.xxdev.XxDevException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The selector thread receives the type and the header of a message with one read. */
class NIOReadMessageStartTest
{
    private SocketChannel writer;
    private SocketChannel reader;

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
    }

    @AfterEach
    void close() throws Exception
    {
        writer.close();
        reader.close();
    }

    private static ByteBuffer prefix(int type, int... header)
    {
        ByteBuffer buffer = ByteBuffer.allocate(NIODeviceUtil.MESSAGE_OVERHEAD);
        buffer.putInt(type);

        for(int field : header)
            buffer.putInt(field);

        return buffer.flip();
    }

    private static ByteBuffer receiveBuffer()
    {
        return ByteBuffer.allocateDirect(NIODeviceUtil.MESSAGE_OVERHEAD);
    }

    @Test
    void theTypeAndTheFieldsOfTheHeaderAreRead() throws Exception
    {
        writer.write(prefix(NIODeviceUtil.RNDZV_START, 3, 7, 11, 4096, -1, 2));

        assertEquals(NIODeviceUtil.RNDZV_START, NIODeviceUtil.readMessageStart(reader, receiveBuffer()));

        int[] expected = {3, 7, 11, 4096, -1, 2};
        for(int i = 0; i < expected.length; i++)
            assertEquals(expected[i], NIODeviceUtil.headerField(i), "field " + i);
    }

    @Test
    void theBytesAfterTheHeaderAreNotConsumed() throws Exception
    {
        writer.write(prefix(NIODeviceUtil.EAGER_MESSAGE, 0, 1, 2, 5, -1, 0));
        writer.write(ByteBuffer.wrap(new byte[] {10, 20, 30, 40, 50}));

        NIODeviceUtil.readMessageStart(reader, receiveBuffer());

        ByteBuffer data = ByteBuffer.allocate(16);
        while(data.position() < 5)
            reader.read(data);

        assertEquals(5, data.position(), "the data of the message is what follows the header");
        assertEquals(10, data.get(0));
        assertEquals(50, data.get(4));
    }

    @Test
    void aPrefixThatArrivesInTwoPiecesIsAssembled() throws Exception
    {
        ByteBuffer all = prefix(NIODeviceUtil.RNDZV_DATA, 1, 2, 3, 4, 5, 6);
        ByteBuffer first = all.duplicate();
        first.limit(10);
        ByteBuffer second = all.duplicate();
        second.position(10);
        writer.write(first);

        Thread late = new Thread(() ->
        {
            try
            {
                Thread.sleep(100);
                writer.write(second);
            }
            catch(Exception e)
            {
                throw new IllegalStateException(e);
            }
        });
        late.start();

        assertEquals(NIODeviceUtil.RNDZV_DATA, NIODeviceUtil.readMessageStart(reader, receiveBuffer()));
        assertEquals(6, NIODeviceUtil.headerField(5));
        late.join();
    }

    @Test
    void aPeerThatClosedTheChannelIsReported() throws Exception
    {
        writer.close();

        assertThrows(XxDevException.class, () -> NIODeviceUtil.readMessageStart(reader, receiveBuffer()));
    }
}
