package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Duration;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import es.udc.gac.fastmpj.it.harness.Result;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a user who comes from 1.0_7 sees: a daemon of that version that is still on a node, and a script that asks for the device
 * that was removed. Both have to say what the matter is.
 */
class WrongDaemonAndDeviceIT
{
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    @TempDir
    static Path tmp;

    static FastMpjHome fastmpj;

    @BeforeAll
    static void extract()
    {
        fastmpj = FastMpjHome.extract(tmp);
    }

    @AfterAll
    static void cleanUp()
    {
        fastmpj.close();
    }

    /** Listens like a daemon of 1.0_7 does with a client that it does not understand: it sends the header of Java serialization and goes. */
    private static ServerSocket oldDaemon() throws IOException
    {
        ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(() ->
        {
            try(server)
            {
                while(true)
                    try(Socket connection = server.accept())
                    {
                        connection.getOutputStream().write(new byte[] {(byte) 0xAC, (byte) 0xED, 0x00, 0x05});
                        connection.getOutputStream().flush();
                    }
            }
            catch(IOException e)
            {
                // closed by the test
            }
        }, "old daemon");
        thread.setDaemon(true);
        thread.start();

        return server;
    }

    @Test
    void fmpjdscanSaysThatItIsADaemonOf107()
    {
        try(ServerSocket old = oldDaemon())
        {
            Result result = fastmpj.run(TIMEOUT, "fmpjdscan", "-host", "127.0.0.1", "-port", String.valueOf(old.getLocalPort()));

            assertEquals(3, result.exitCode(), result.toString());
            assertTrue(result.contains("1.0_7"), result.toString());
        }
        catch(IOException e)
        {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void fmpjexecSaysThatTheDaemonCannotBeUsedBecauseItIsOf107() throws IOException
    {
        try(ServerSocket old = oldDaemon())
        {
            Path hostfile = fastmpj.writeHostfile("127.0.0.1");
            Result result = fastmpj.run(TIMEOUT, "fmpjexec", "-np", "1", "-hostfile", hostfile.toString(), "-port", String.valueOf(old.getLocalPort()), "-dev",
                    "niodev", "-cp", fastmpj.path().resolve("lib").resolve("mpj-examples.jar").toString(), "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

            assertEquals(1, result.exitCode(), result.toString());
            assertTrue(result.contains("cannot be used"), result.toString());
            assertTrue(result.contains("1.0_7"), result.toString());
        }
    }

    @Test
    void aDeviceThatIsNotInstalledIsAUsageErrorThatListsTheOnesThatAre()
    {
        Result result = fastmpj.run(TIMEOUT, "fmpjrun", "-np", "1", "-dev", "iodev", "-cp", fastmpj.path().resolve("lib").resolve("mpj-examples.jar").toString(),
                "-class", "es.udc.gac.fastmpj.examples.HelloWorld");

        assertEquals(2, result.exitCode(), result.toString());
        assertTrue(result.contains("iodev: device not found"), result.toString());
        assertTrue(result.contains("niodev"), result.toString());
        assertTrue(!result.contains("Exception"), result.toString());
    }
}
