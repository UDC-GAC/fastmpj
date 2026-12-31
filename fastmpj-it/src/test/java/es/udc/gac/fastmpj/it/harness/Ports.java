package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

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
    /** niodev listens on two consecutive ports for each rank, from the one of {@code -dport} up; no other device uses more */
    private static final int PORTS_PER_RANK = 2;

    private Ports()
    {}

    /** A port that nobody is listening on, in the range where the runtime accepts it (above 1024). */
    public static int free()
    {
        return find(1, Ports::isFree);
    }

    /** A port for {@code -dport} with this number of ranks in the machine: the first of the consecutive free ports that they need. */
    public static int freeRange(int ranks)
    {
        return find(PORTS_PER_RANK * ranks, base -> areFreeFor(ranks, base));
    }

    static boolean areFreeFor(int ranks, int base)
    {
        return IntStream.range(base, base + PORTS_PER_RANK * ranks).allMatch(Ports::isFree);
    }

    private static int find(int count, IntPredicate valid)
    {
        for(int attempt = 0; attempt < 200; attempt++)
        {
            int base = ThreadLocalRandom.current().nextInt(12_000, 32_000 - count);

            if(valid.test(base))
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
