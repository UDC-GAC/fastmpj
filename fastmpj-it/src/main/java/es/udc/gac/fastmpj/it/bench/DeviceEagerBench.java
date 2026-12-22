package es.udc.gac.fastmpj.it.bench;

import java.util.Arrays;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * Microbenchmark of the small (eager) messages at the device layer, for comparing a device before and after a change in its path of small messages
 * on a real network. It is not a test: it checks nothing and the integration tests do not run it. Run it with two processes, for example
 * <pre>
 * fmpjrun -np 2 -dev ibvdev [-Dbench.rounds=200 -Dbench.batch=16 -Dbench.sizes=8,256,4096] -cp &lt;fastmpj-it classes&gt; -class es.udc.gac.fastmpj.it.bench.DeviceEagerBench
 * </pre>
 * and, if it can be, with the two processes on different nodes. Every figure is the median of the rounds, in microseconds per operation:
 * <ul>
 * <li><b>irecv already arrived</b>: the receiver posts {@code irecv} and waits for it when the message was already in the device (the cost of the call
 * itself, the data copy and the Java/native crossing; no network time is in it). The sender sends {@code batch} messages and a mark, and the receiver
 * starts when it has the mark.</li>
 * <li><b>irecv ping-pong</b>: half the round trip of a message that the receiver gets with {@code irecv} + {@code iwait} and answers with {@code send}
 * (the latency of a small message, with the receive posted before the message arrives).</li>
 * <li><b>issend</b>: {@code issend} + {@code iwait} until the receiver has matched the message, with the receiver in a blocking {@code recv}.</li>
 * </ul>
 * {@code bench.batch} must be smaller than the number of receive buffers of the device for each process (48 by default in ibvdev), or the sender
 * blocks before the mark can arrive. The sizes are in bytes and must be below the rendezvous threshold of the device to be eager.
 */
public final class DeviceEagerBench
{
    private static final int CONTEXT = 1, MARK = 1, ACK = 2, WORK = 3, ECHO = 4;

    private static Device device;
    private static ProcessID[] pids;
    private static int rank;

    private DeviceEagerBench()
    {}

    public static void main(String[] args) throws Exception
    {
        device = Device.getDevice();
        pids = device.init(args);
        rank = device.id().getRank();

        if(pids.length != 2)
        {
            if(rank == 0)
                System.err.println("DeviceEagerBench needs exactly 2 processes");

            device.finish();
            return;
        }

        device.createContext(CONTEXT, pids);

        int rounds = Integer.getInteger("bench.rounds", 200);
        int batch = Integer.getInteger("bench.batch", 16);
        String[] sizes = System.getProperty("bench.sizes", "8,256,4096").split(",");

        if(rank == 0)
            System.out.println("device " + device.getClass().getSimpleName() + ", rounds " + rounds + ", batch " + batch + "; median, microseconds per operation");

        for(String text : sizes)
        {
            int size = Integer.parseInt(text.trim());
            double arrived = arrived(size, rounds, batch);
            double pingpong = pingpong(size, rounds * 5);
            double issend = issend(size, rounds * 5);

            if(rank == 1)
                System.out.printf("size %6d bytes: irecv already arrived %8.3f   issend %8.3f%n", size, arrived, issend);
            else
                System.out.printf("size %6d bytes: irecv ping-pong (one way) %8.3f%n", size, pingpong);
        }

        // Nobody shuts the device down while the other still has something to receive
        byte[] token = new byte[1];

        if(rank == 1)
            device.send(token, 0, 1, peer(), ACK, CONTEXT);
        else
            device.recv(token, 0, 1, peer(), ACK, CONTEXT);

        device.finish();
    }

    private static ProcessID peer()
    {
        return pids[1 - rank];
    }

    private static double median(double[] values)
    {
        Arrays.sort(values);
        return values[values.length / 2];
    }

    /** Rank 1 gives the time per {@code irecv} + {@code iwait} of messages that are already there; rank 0 returns 0 */
    private static double arrived(int size, int rounds, int batch) throws Exception
    {
        byte[] data = new byte[size];
        byte[] one = new byte[1];
        byte[][] into = new byte[batch][size];
        double[] times = new double[rounds + 20];

        for(int round = 0; round < times.length; round++)
        {
            if(rank == 0)
            {
                for(int i = 0; i < batch; i++)
                    device.send(data, 0, size, peer(), WORK, CONTEXT);

                device.send(one, 0, 1, peer(), MARK, CONTEXT);
                device.recv(one, 0, 1, peer(), ACK, CONTEXT);
            }
            else
            {
                device.recv(one, 0, 1, peer(), MARK, CONTEXT);

                long start = System.nanoTime();

                for(int i = 0; i < batch; i++)
                {
                    Request request = device.irecv(into[i], 0, size, peer(), WORK, CONTEXT, null);
                    request.iwait();
                }

                times[round] = (System.nanoTime() - start) / 1000.0 / batch;
                device.send(one, 0, 1, peer(), ACK, CONTEXT);
            }
        }

        return rank == 1 ? median(Arrays.copyOfRange(times, 20, times.length)) : 0;
    }

    /** Rank 0 gives half the round trip of a message answered by the other process */
    private static double pingpong(int size, int iterations) throws Exception
    {
        byte[] data = new byte[size];
        byte[] got = new byte[size];
        int warmup = 200;
        long start = 0;

        for(int i = 0; i < iterations + warmup; i++)
        {
            if(i == warmup)
                start = System.nanoTime();

            if(rank == 0)
            {
                device.send(data, 0, size, peer(), WORK, CONTEXT);
                device.recv(got, 0, size, peer(), ECHO, CONTEXT);
            }
            else
            {
                device.irecv(got, 0, size, peer(), WORK, CONTEXT, null).iwait();
                device.send(data, 0, size, peer(), ECHO, CONTEXT);
            }
        }

        return rank == 0 ? (System.nanoTime() - start) / 1000.0 / iterations / 2 : 0;
    }

    /** Rank 0 times {@code issend} + {@code iwait}; the figure is given by rank 1, which has run the same exchange, as the time between its receives */
    private static double issend(int size, int iterations) throws Exception
    {
        byte[] data = new byte[size];
        byte[] got = new byte[size];
        int warmup = 200;
        long start = 0;

        for(int i = 0; i < iterations + warmup; i++)
        {
            if(i == warmup)
                start = System.nanoTime();

            if(rank == 0)
                device.issend(data, 0, size, peer(), WORK, CONTEXT).iwait();
            else
                device.recv(got, 0, size, peer(), WORK, CONTEXT);
        }

        return rank == 1 ? (System.nanoTime() - start) / 1000.0 / iterations : 0;
    }
}
