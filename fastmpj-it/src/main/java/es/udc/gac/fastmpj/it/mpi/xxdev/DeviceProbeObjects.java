package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * The status of a probe of a message of objects has the number of objects (MPI-1.3 3.8: the same datatypes are allowed in a probe as in the receive, so that the
 * count can be used to make room for the message; {@code Status.getNumObj} is how the device says it), whether the message is small (eager), large (rendezvous: only
 * the control message has arrived when it is probed), empty, or sent to the process itself, and whether it is probed with {@code probe} or with {@code iprobe}.
 */
@MpiProgram(np = {2}, knownFailures = @MpiProgram.Failure(device = MpiProgram.Device.MPIDEV, reason = "mpidev cannot tell the number of objects of a message that is probed, the count is 0"))
public class DeviceProbeObjects
{
    /** A message of this many bytes is far over the protocol switch limit of the devices (the default is 64 KiB). */
    private static final int LARGE = 300_000;

    private static final int CONTEXT = 1;
    private static final int SMALL_TAG = 5, LARGE_TAG = 6, EMPTY_TAG = 7, SELF_TAG = 8, POLLED_TAG = 9;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 0)
        {
            device.send(small(), 0, 3, Devices.pid(1), SMALL_TAG, CONTEXT);
            device.send(large(), 0, 2, Devices.pid(1), LARGE_TAG, CONTEXT);
            device.send(new Object[0], 0, 0, Devices.pid(1), EMPTY_TAG, CONTEXT);
            device.send(small(), 0, 3, Devices.pid(1), POLLED_TAG, CONTEXT);
        }
        else
        {
            Status probed = device.probe(Devices.pid(0), SMALL_TAG, CONTEXT);

            Check.equal(3, probed.getNumObj(), "the objects of a probe of a small message");
            Check.equal(probed.getNumObj(), device.probe(Devices.pid(0), SMALL_TAG, CONTEXT).getNumObj(), "the objects of a second probe of the same message");
            Check.equal(3, device.recv(new Object[3], 0, 3, Devices.pid(0), SMALL_TAG, CONTEXT).getNumObj(), "the objects of the receive of the message that was probed");

            probed = device.probe(Devices.pid(0), LARGE_TAG, CONTEXT);
            Check.equal(2, probed.getNumObj(), "the objects of a probe of a large message");
            Check.that(probed.getBytes() >= LARGE, "the size of a probe of a large message is only " + probed.getBytes() + " bytes");

            Object[] got = new Object[probed.getNumObj()];

            device.recv(got, 0, got.length, Devices.pid(0), LARGE_TAG, CONTEXT);
            Check.equal(LARGE, ((byte[]) got[1]).length, "the large object that was received");

            Check.equal(0, device.probe(Devices.pid(0), EMPTY_TAG, CONTEXT).getNumObj(), "the objects of a probe of an empty message");
            device.recv(new Object[0], 0, 0, Devices.pid(0), EMPTY_TAG, CONTEXT);

            Status polled = null;
            long deadline = System.nanoTime() + 20_000_000_000L;

            while(polled == null && System.nanoTime() < deadline)
                polled = device.iprobe(Devices.pid(0), POLLED_TAG, CONTEXT);

            Check.that(polled != null, "iprobe never found a message that was sent");
            Check.equal(3, polled.getNumObj(), "the objects of iprobe");
            device.recv(new Object[3], 0, 3, Devices.pid(0), POLLED_TAG, CONTEXT);
        }

        // Every process probes a message that it sent to itself
        Request self = device.isend(small(), 0, 3, Devices.pid(Devices.rank), SELF_TAG, CONTEXT);
        Status probed = device.probe(Devices.pid(Devices.rank), SELF_TAG, CONTEXT);

        Check.equal(3, probed.getNumObj(), "the objects of a probe of a message to the process itself");
        Check.equal(3, device.probe(Devices.pid(Devices.rank), SELF_TAG, CONTEXT).getNumObj(), "the objects of a second probe of the message to the process itself");
        device.recv(new Object[3], 0, 3, Devices.pid(Devices.rank), SELF_TAG, CONTEXT);
        self.iwait();

        Devices.done();
    }

    private static Object[] small()
    {
        return new Object[] {"a", Integer.valueOf(2), new int[] {3}};
    }

    private static Object[] large()
    {
        return new Object[] {"b", new byte[LARGE]};
    }
}
