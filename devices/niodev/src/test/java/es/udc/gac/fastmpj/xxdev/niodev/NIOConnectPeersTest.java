package es.udc.gac.fastmpj.xxdev.niodev;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * How a process connects to the others when the device starts. The process of the test is one of a job whose other processes are plain sockets that the
 * test opens when it wants, so that they can come early, late or all at once.
 */
@Timeout(60)
class NIOConnectPeersTest
{
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private final List<AutoCloseable> open = new ArrayList<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private Thread connecting;
    private int[] ports;

    @AfterEach
    void tearDown() throws Exception
    {
        if(connecting != null)
        {
            /* A test that failed may have left it waiting for processes that will never come */
            for(int i = 0; i < NIODevice.myRank && connecting.isAlive(); i++)
                if(NIODevice.writableChannels[i] == null)
                    listenAsRank(i);

            for(int i = NIODevice.myRank + 1; i < NIODevice.nprocs && connecting.isAlive(); i++)
                if(NIODevice.writableChannels[i] == null)
                    connectAsRank(i);

            connecting.join(20_000);
            NIODeviceUtil.stopSelectorThread();
        }

        for(AutoCloseable c : open)
            c.close();

        for(int i = 0; i < NIODevice.nprocs; i++)
        {
            close(NIODevice.writableChannels[i]);
            close(NIODevice.readableChannels[i]);
        }

        close(NIODevice.writableServerChannel);
        close(NIODevice.readableServerChannel);
        close(NIODevice.selector);
        NIOProgress.reset();
    }

    private static void close(AutoCloseable c) throws Exception
    {
        if(c != null)
            c.close();
    }

    /* What NIODevice.init() leaves before it connects, with free ports instead of consecutive ones */
    private void job(int rank, int nprocs) throws IOException
    {
        NIOProgress.reset();
        NIODevice.myRank = rank;
        NIODevice.nprocs = nprocs;
        NIODevice.processNames = new String[nprocs];
        NIODevice.pids = new ProcessID[nprocs];
        NIODevice.writableChannels = new SocketChannel[nprocs];
        NIODevice.readableChannels = new SocketChannel[nprocs];
        NIODevice.writeLocks = new Semaphore[nprocs];
        NIODevice.readLocks = new Semaphore[nprocs];
        NIODevice.writableServerChannel = null;
        NIODevice.readableServerChannel = null;
        ports = new int[nprocs];

        for(int i = 0; i < nprocs; i++)
        {
            NIODevice.processNames[i] = LOOPBACK.getHostAddress();
            NIODevice.pids[i] = new ProcessID(i);
            NIODevice.writeLocks[i] = new Semaphore(1);
            NIODevice.readLocks[i] = new Semaphore(1);

            if(i <= rank)
                ports[i] = twoFreePorts();
        }

        NIODevice.myPort = ports[rank];
    }

    /*
     * Below the range of the ports that the system chooses, as those of a job: a client that tries again and again a port of that range ends up with the
     * same one as its own port, and connects to itself.
     */
    private static int twoFreePorts()
    {
        while(true)
        {
            int port = ThreadLocalRandom.current().nextInt(10_000, 16_000) * 2;

            try(ServerSocketChannel first = ServerSocketChannel.open(); ServerSocketChannel second = ServerSocketChannel.open())
            {
                first.bind(new InetSocketAddress(LOOPBACK, port));
                second.bind(new InetSocketAddress(LOOPBACK, port + 1));
                return port;
            }
            catch(IOException taken)
            {
                /* Another pair */
            }
        }
    }

    private void startConnecting()
    {
        connecting = new Thread(() ->
        {
            try
            {
                new NIODevice().connectPeers(LOOPBACK, ports);
            }
            catch(Throwable e)
            {
                failure.set(e);
            }
        });
        connecting.setDaemon(true);
        connecting.start();
    }

    private void listenAsRank(int rank) throws IOException
    {
        for(int i = 0; i < 2; i++)
        {
            ServerSocketChannel server = ServerSocketChannel.open();
            open.add(server);
            server.socket().setReuseAddress(true);
            server.bind(new InetSocketAddress(LOOPBACK, ports[rank] + i));
        }
    }

    private void connectAsRank(int rank) throws IOException
    {
        for(int i = 0; i < 2; i++)
        {
            SocketChannel channel = SocketChannel.open(new InetSocketAddress(LOOPBACK, ports[NIODevice.myRank] + i));
            open.add(channel);
            channel.write(ByteBuffer.allocate(4).putInt(0, rank));
        }
    }

    private static SocketChannel accepted(int rank)
    {
        synchronized(NIODevice.writableChannels)
        {
            return NIODevice.writableChannels[rank];
        }
    }

    /* The limit of Linux. The file has to be read with one call: a second one gets nothing, and Files.readString() starts with a read of one byte */
    private static int longestQueue() throws IOException
    {
        Path limit = Path.of("/proc/sys/net/core/somaxconn");

        if(!Files.exists(limit))
            return Integer.MAX_VALUE;

        try(InputStream in = new FileInputStream(limit.toFile()))
        {
            byte[] text = new byte[32];
            return Integer.parseInt(new String(text, 0, in.read(text), StandardCharsets.US_ASCII).trim());
        }
    }

    /* All the processes connect to the first ones at the same time, and more than 50 (the default of Java) did not fit in the queue */
    @Test
    void theQueueOfConnectionsHasRoomForAllTheProcesses() throws Exception
    {
        final int nprocs = 200;
        assumeTrue(longestQueue() >= nprocs, "the system does not allow a queue so long");

        job(0, nprocs);
        NIODevice.selector = Selector.open();
        new NIODevice().listenForPeers(LOOPBACK, ports);

        for(int port = ports[0]; port <= ports[0] + 1; port++)
        {
            int connected = 0;

            try
            {
                for(; connected < nprocs - 1; connected++)
                {
                    Socket client = new Socket();
                    open.add(client);
                    client.connect(new InetSocketAddress(LOOPBACK, port), 900);
                }
            }
            catch(SocketTimeoutException full)
            {
                /* The assertion tells how many got in */
            }

            assertEquals(nprocs - 1, connected, "connections that nobody has accepted yet");
        }
    }

    @Test
    void aProcessAcceptsConnectionsWhileItWaitsForAnotherOne() throws Exception
    {
        job(1, 3);
        startConnecting();

        /* It listens before anything else, but it may not have got there yet */
        for(boolean connected = false; !connected;)
        {
            try
            {
                connectAsRank(2);
                connected = true;
            }
            catch(IOException notListening)
            {
                Thread.sleep(5);
            }
        }

        for(int i = 0; i < 1000 && accepted(2) == null; i++)
            Thread.sleep(5);

        assertNotNull(accepted(2), "rank 2 is accepted although rank 0 is not there");
        assertTrue(connecting.isAlive());

        listenAsRank(0);
        connecting.join(20_000);
        assertTrue(!connecting.isAlive(), "it ends when rank 0 comes");
        assertNull(failure.get());

        for(int peer : new int[]{0, 2})
        {
            assertNotNull(NIODevice.writableChannels[peer]);
            assertNotNull(NIODevice.readableChannels[peer]);
        }
    }

    /* The first message of a process that this one has connected to is read, whatever the selector thread was doing when the channel was added */
    @Test
    void theChannelsThatItOpensAreRead() throws Exception
    {
        List<Integer> read = new ArrayList<>();
        job(1, 2);
        listenAsRank(0);
        NIOProgress.processor = scratch ->
        {
            /* A wake-up without any message */
            if(NIODevice.selector.selectedKeys().isEmpty())
                return;

            synchronized(read)
            {
                read.add(NIODevice.selector.selectedKeys().size());
                NIODevice.selector.selectedKeys().clear();
                NIODevice.selector.keys().forEach(key -> key.interestOps(0));
                read.notifyAll();
            }
        };
        startConnecting();

        /* The first port of rank 0 is the one that this process reads from */
        SocketChannel peer = ((ServerSocketChannel) open.get(0)).accept();
        open.add(peer);
        connecting.join(20_000);
        assertTrue(!connecting.isAlive());
        Thread.sleep(50);
        peer.write(ByteBuffer.allocate(1));

        synchronized(read)
        {
            if(read.isEmpty())
                read.wait(5_000);

            assertEquals(List.of(1), read);
        }
    }

    /*
     * The connections of a process go to different ports, so they can share their local ports. If they did not, a large job would take all those of a node,
     * and the next one could not start until the system frees them, a minute later. It needs a system with few local ports, so it runs in another process
     * with a network of its own, if the system lets an ordinary user have one (unshare, on Linux).
     */
    @Test
    void theConnectionsAreNotLimitedByTheNumberOfLocalPorts() throws Exception
    {
        assumeTrue(inItsOwnNetwork("true") == 0, "a process cannot have a network of its own here");

        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        assertEquals(0, inItsOwnNetwork(java, "-cp", classPath, FewLocalPorts.class.getName()), "exit code of the process with 64 local ports");
    }

    private static int inItsOwnNetwork(String... command) throws Exception
    {
        List<String> line = new ArrayList<>(List.of("unshare", "-Urn", "sh", "-c",
                "ip link set lo up && echo 40000 40063 > /proc/sys/net/ipv4/ip_local_port_range && exec \"$@\"", "sh"));
        line.addAll(List.of(command));

        try
        {
            Process process = new ProcessBuilder(line).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

            if(process.waitFor(20, TimeUnit.SECONDS))
                return process.exitValue();

            process.destroyForcibly().waitFor();
            return -1;
        }
        catch(IOException noSuchCommand)
        {
            return -1;
        }
    }

    /** Rank 50 of a job of 51: it opens two connections with each of the others. */
    static final class FewLocalPorts
    {
        public static void main(String[] args) throws Exception
        {
            NIOConnectPeersTest test = new NIOConnectPeersTest();
            test.job(50, 51);

            for(int i = 0; i < 50; i++)
                test.listenAsRank(i);

            new NIODevice().connectPeers(LOOPBACK, test.ports);
            System.exit(NIOSelectorThread.getConnectedSocketChannels(NIODevice.writableChannels) == 51 ? 0 : 1);
        }
    }

    @Test
    void aProcessThatWaitsForAnotherOneDoesNotSpin() throws Exception
    {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadCpuTimeSupported());

        job(1, 2);
        startConnecting();
        Thread.sleep(300); /* the classes are loaded and the selector is open */

        long cpu = threads.getThreadCpuTime(connecting.getId());
        Thread.sleep(1000);
        cpu = threads.getThreadCpuTime(connecting.getId()) - cpu;

        assertTrue(connecting.isAlive());
        assertTrue(cpu < 300_000_000L, cpu / 1_000_000 + " ms of CPU in a second");
    }
}
