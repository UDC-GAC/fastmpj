package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Free TCP ports, so that tests do not depend on the ones that the commands use by default.
 *
 * <p>They are taken below 32768, where Linux starts to hand out the ports of outgoing connections. The
 * runtime checks that a daemon has started by trying to connect to it as fast as it can: if one of those
 * attempts gets the very port of the daemon as its local port, TCP connects the socket to itself, which
 * keeps the daemon from listening and still looks like a daemon that answers (the runtime recognizes that
 * connection now, and says that there is no daemon, but the tests keep to this range; with the default port, 11030, it cannot happen).
 */
public final class Ports
{
    private Ports()
    {}

    /** A port that nobody is listening on, in the range where the runtime accepts it (above 1024). */
    public static int free()
    {
        return freeRange(1);
    }

    /** The first of {@code count} consecutive free ports (devices use one port per rank, from the one they are given). */
    public static int freeRange(int count)
    {
        for(int attempt = 0; attempt < 200; attempt++)
        {
            int base = ThreadLocalRandom.current().nextInt(12_000, 32_000 - count);
            boolean free = true;

            for(int i = 0; i < count && free; i++)
                free = isFree(base + i);

            if(free)
                return base;
        }

        throw new IllegalStateException("no free range of " + count + " ports found");
    }

    // The socket is only opened to know whether the port can be bound
    @SuppressWarnings("try")
    private static boolean isFree(int port)
    {
        try(ServerSocket socket = new ServerSocket(port))
        {
            return true;
        }
        catch(IOException e)
        {
            return false;
        }
    }
}
