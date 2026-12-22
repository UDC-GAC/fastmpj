package es.udc.gac.fastmpj.runtime.fmpjdaemon;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * When nothing listens on a port and a client keeps trying, the system can give the client that very port as the local one, and TCP
 * then connects the socket to itself. That is not a daemon, and it looks like one that answers: a command that waits for a daemon to
 * start would take it for started.
 */
class SelfConnectionTest
{
    private static int freePort() throws IOException
    {
        try(ServerSocket probe = new ServerSocket(0))
        {
            return probe.getLocalPort();
        }
    }

    @Test
    void aSocketThatIsConnectedToItselfIsRecognized() throws IOException
    {
        int port = freePort();

        try(Socket socket = new Socket())
        {
            socket.bind(new InetSocketAddress("127.0.0.1", port));
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1000);

            assertTrue(DaemonConnector.connectedToItself(socket));
        }
    }

    @Test
    void connectingToItselfIsReportedAsNobodyListening() throws IOException
    {
        int port = freePort();
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", port);
        Socket socket = new Socket();
        socket.bind(address);

        ConnectException e = assertThrows(ConnectException.class, () -> new DaemonConnector(new byte[32], 1000, 1000).connect(socket, address, "127.0.0.1", port));

        assertTrue(e.getMessage().contains("nothing listens on 127.0.0.1:" + port), e.getMessage());
        assertTrue(socket.isClosed(), "the socket is closed");
    }

    @Test
    void probingAPortWhereTheConnectionGoesToItselfSaysThereIsNoDaemon() throws IOException
    {
        int port = freePort();
        InetSocketAddress address = new InetSocketAddress("127.0.0.1", port);
        Socket socket = new Socket();
        socket.bind(address);
        DaemonConnector connector = new DaemonConnector(new byte[32], 1000, 1000);

        IOException failure = assertThrows(IOException.class, () -> connector.connect(socket, address, "127.0.0.1", port));

        assertEquals(DaemonConnector.Probe.Status.NOT_RUNNING, connector.classify(failure, "127.0.0.1", port).status());
    }

    @Test
    void aSocketWhoseOtherEndHasItsPortButAnotherAddressIsNotConnectedToItself() throws IOException
    {
        int port = freePort();

        try(ServerSocket server = new ServerSocket(port, 1, java.net.InetAddress.getByName("127.0.0.2")); Socket socket = new Socket())
        {
            socket.bind(new InetSocketAddress("127.0.0.1", port));
            socket.connect(new InetSocketAddress("127.0.0.2", port), 1000);

            assertEquals(server.getLocalPort(), socket.getLocalPort());
            assertFalse(DaemonConnector.connectedToItself(socket));
        }
    }

    @Test
    void aSocketConnectedToAnotherEndIsNot() throws IOException
    {
        try(ServerSocket server = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")); Socket socket = new Socket("127.0.0.1", server.getLocalPort()))
        {
            assertFalse(DaemonConnector.connectedToItself(socket));
        }
    }
}
