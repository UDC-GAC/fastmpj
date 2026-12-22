package es.udc.gac.fastmpj.xxdev.niodev;

import java.net.Socket;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class NIOSocketBuffersTest
{
    @AfterEach
    void restoreDefaults()
    {
        NIODeviceUtil.SEND_BUFFER_SIZE = 0;
        NIODeviceUtil.RECV_BUFFER_SIZE = 0;
    }

    @Test
    void withoutAValueTheOperatingSystemSizesTheBuffer()
    {
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", null));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", ""));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "   "));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "0"));
    }

    @Test
    void aSizeOfAtLeastTheMinimumIsKept()
    {
        assertEquals(524288, NIODeviceUtil.parseBufferSize("SO_RCVBUF", "524288"));
        assertEquals(65536, NIODeviceUtil.parseBufferSize("SO_RCVBUF", " 65536 "));
        assertEquals(NIODeviceUtil.MIN_SOCKET_BUFFER_SIZE, NIODeviceUtil.parseBufferSize("SO_RCVBUF", Integer.toString(NIODeviceUtil.MIN_SOCKET_BUFFER_SIZE)));
    }

    @Test
    void aValueThatMakesNoSenseIsIgnored()
    {
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "big"));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "4096"));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "-1"));
        assertEquals(0, NIODeviceUtil.parseBufferSize("SO_SNDBUF", "99999999999"));
    }

    @Test
    void zeroDoesNotTouchTheSocket() throws Exception
    {
        try(Socket reference = new Socket(); Socket socket = new Socket())
        {
            NIODeviceUtil.SEND_BUFFER_SIZE = 0;
            NIODeviceUtil.RECV_BUFFER_SIZE = 0;
            NIODeviceUtil.configureSocketBuffers(socket);

            assertEquals(reference.getSendBufferSize(), socket.getSendBufferSize());
            assertEquals(reference.getReceiveBufferSize(), socket.getReceiveBufferSize());
        }
    }

    @Test
    void aSizeIsAppliedToTheSocket() throws Exception
    {
        try(Socket reference = new Socket(); Socket socket = new Socket())
        {
            assumeTrue(reference.getSendBufferSize() != 131072 && reference.getReceiveBufferSize() != 131072, "this machine gives 131072 to a socket that asks for nothing");
            NIODeviceUtil.SEND_BUFFER_SIZE = 131072;
            NIODeviceUtil.RECV_BUFFER_SIZE = 131072;
            NIODeviceUtil.configureSocketBuffers(socket);

            assertEquals(131072, socket.getSendBufferSize());
            assertEquals(131072, socket.getReceiveBufferSize());
        }
    }
}
