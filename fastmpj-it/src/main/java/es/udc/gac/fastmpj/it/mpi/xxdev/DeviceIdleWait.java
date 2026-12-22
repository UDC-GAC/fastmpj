package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;

/**
 * A process that waits for a message does not use a processor while it waits: the thread that waits in {@code recv} or in
 * {@code probe} uses a small part of the time that it waits, not all of it, as it would if it polled without pause. It matters when
 * there are more processes than processors, because the one that waits would take the time of the one that has to send, and also
 * because a core that spins costs energy and, with hyper-threading, slows its sibling.
 * <p>
 * Only the devices of the Java code: mpidev and ibvdev poll inside the native library.
 */
@MpiProgram(np = {2}, timeoutSeconds = 60, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV})
public class DeviceIdleWait
{
    private static final long WAIT_MILLIS = 1500;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();

        Check.that(threads.isCurrentThreadCpuTimeSupported(), "this JVM cannot tell the processor time of a thread");

        if(Devices.rank == 0)
        {
            Thread.sleep(WAIT_MILLIS);
            device.send(new int[] {1}, 0, 1, Devices.pid(1), 1, 1);
            Thread.sleep(WAIT_MILLIS);
            device.send(new int[] {2}, 0, 1, Devices.pid(1), 2, 1);
        }
        else
        {
            int[] received = new int[1];

            long wall = System.nanoTime();
            long cpu = threads.getCurrentThreadCpuTime();
            device.recv(received, 0, 1, Devices.pid(0), 1, 1);
            checkIdle("recv", System.nanoTime() - wall, threads.getCurrentThreadCpuTime() - cpu);
            Check.equal(1, received[0], "the message of the receive that waited");

            wall = System.nanoTime();
            cpu = threads.getCurrentThreadCpuTime();
            device.probe(Devices.pid(0), 2, 1);
            checkIdle("probe", System.nanoTime() - wall, threads.getCurrentThreadCpuTime() - cpu);

            device.recv(received, 0, 1, Devices.pid(0), 2, 1);
            Check.equal(2, received[0], "the message of the probe that waited");
        }

        Devices.done();
    }

    /** Polling would use all the time that it waits; a third of it leaves a wide margin for a busy machine. */
    private static void checkIdle(String operation, long wallNanos, long cpuNanos)
    {
        Check.that(wallNanos > WAIT_MILLIS * 500_000L, operation + " did not wait for the message: " + wallNanos / 1_000_000 + " ms");
        Check.that(cpuNanos < wallNanos / 3, operation + " used " + cpuNanos / 1_000_000 + " ms of processor time while it waited " + wallNanos / 1_000_000 + " ms");
    }
}
