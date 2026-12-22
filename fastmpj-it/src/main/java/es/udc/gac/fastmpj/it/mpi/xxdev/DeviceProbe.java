package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * {@code Device.probe} and {@code Device.iprobe} (Javadoc of {@code es.udc.gac.fastmpj.xxdev.Device}, MPI-1.3 3.8): {@code iprobe} gives {@code null} when there is no message that matches and the status
 * when there is, and {@code probe} waits for one; the status has the source, the tag and the size of the message, which is not received, so the same probe gives the same status
 * again and a receive gets the message after it; a message of another context is not seen, and the wild-cards work as in a receive.
 */
@MpiProgram(np = {2}, knownFailures = @MpiProgram.Failure(device = MpiProgram.Device.MPIDEV, reason = "mpidev cannot tell the number of objects of a message that is probed, the count is 0"))
public class DeviceProbe
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 1)
        {
            Check.that(device.iprobe(Devices.pid(0), 3, 1) == null, "iprobe with no message gave a status");
            Check.that(device.iprobe(Device.ANY_PID, Device.ANY_TAG, 1) == null, "iprobe for any source and tag with no message gave a status");

            // Tell the sender to go on; probe waits for the message
            device.send(new byte[1], 0, 1, Devices.pid(0), 1, 2);

            Status probed = device.probe(Devices.pid(0), 3, 1);

            Check.equal(0, probed.getSource().getRank(), "the source of the probe");
            Check.equal(3, probed.getTag(), "the tag of the probe");
            Check.equal(24, probed.getBytes(), "the bytes of the probe");

            // The message is still there: the same probe and the wild-cards see it, and a probe of another context, tag or source does not
            Status again = device.iprobe(Device.ANY_PID, Device.ANY_TAG, 1);

            Check.that(again != null, "the message that was probed is not there");
            Check.equal(3, again.getTag(), "the tag of the probe for any source and tag");
            Check.equal(24, again.getBytes(), "the bytes of the probe for any source and tag");
            Check.that(device.iprobe(Devices.pid(0), 3, 2) == null, "a message of the context 1 was seen from the context 2");
            Check.that(device.iprobe(Devices.pid(0), 4, 1) == null, "a message of the tag 3 was seen with the tag 4");

            // Receiving it takes it away
            int[] ints = new int[6];

            device.recv(ints, 0, 6, Devices.pid(0), 3, 1);
            Check.equal(new int[] {1, 2, 3, 4, 5, 6}, ints, "the message after the probe");
            Check.that(device.iprobe(Device.ANY_PID, Device.ANY_TAG, 1) == null, "the message that was received is still there");

            // A probe of a message of objects counts the objects (niodev does not know them until it receives the message, see DeviceProbeObjects)
            Status objects = device.probe(Devices.pid(0), 5, 1);

            if(!"niodev".equals(device.getDeviceName()))
                Check.equal(2, objects.getNumObj(), "the objects of a probe");

            device.recv(new Object[2], 0, 2, Devices.pid(0), 5, 1);

            // A message that arrives later is seen by iprobe when it has arrived (iprobe is polled, with a limit)
            device.send(new byte[1], 0, 1, Devices.pid(0), 6, 2);

            long end = System.nanoTime() + 30_000_000_000L;
            Status late;

            while((late = device.iprobe(Devices.pid(0), 7, 1)) == null)
            {
                Check.that(System.nanoTime() < end, "iprobe did not see the message in 30 s");
                Thread.sleep(1);
            }

            Check.equal(7, late.getTag(), "the tag of the message that iprobe saw");
            Check.equal(1, late.getBytes(), "the bytes of the message that iprobe saw");
            device.recv(new byte[1], 0, 1, Devices.pid(0), 7, 1);
        }
        else
        {
            device.recv(new byte[1], 0, 1, Devices.pid(1), 1, 2);
            Thread.sleep(300);
            device.send(new int[] {1, 2, 3, 4, 5, 6}, 0, 6, Devices.pid(1), 3, 1);
            device.send(new Object[] {"a", Integer.valueOf(2)}, 0, 2, Devices.pid(1), 5, 1);
            device.recv(new byte[1], 0, 1, Devices.pid(1), 6, 2);
            Thread.sleep(300);
            device.send(new byte[] {9}, 0, 1, Devices.pid(1), 7, 1);
        }

        // A message to the process itself is probed in the same way: its size, the same status again, and the receive that comes after gets the message
        Request self = device.isend(new int[] {7, 8, 9}, 0, 3, Devices.pid(Devices.rank), 8, 1);
        Status mine = device.probe(Devices.pid(Devices.rank), 8, 1);

        Check.equal(12, mine.getBytes(), "the bytes of a probe of a message to the process itself");
        Check.equal(12, device.probe(Devices.pid(Devices.rank), 8, 1).getBytes(), "the bytes of a second probe of a message to the process itself");

        int[] got = new int[3];

        device.recv(got, 0, 3, Devices.pid(Devices.rank), 8, 1);
        Check.equal(new int[] {7, 8, 9}, got, "the message to the process itself after the probes");
        self.iwait();

        Devices.done();
    }
}
