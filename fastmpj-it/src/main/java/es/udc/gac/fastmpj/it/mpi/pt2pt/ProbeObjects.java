package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.Status;

/**
 * The count of a probed message of objects (MPI-1.3 3.8: "the status ... can be used to find out the length of the message"; mpiJava 1.2 {@code Status.Get_count}
 * with {@code MPI.OBJECT}): {@code Probe} and {@code Iprobe} say how many objects the message has, so the receiver can make room for exactly those before the receive,
 * for a small message and for a large one (which a device may handle with another protocol).
 */
@MpiProgram(np = {2}, knownFailures = @MpiProgram.Failure(device = MpiProgram.Device.MPIDEV, reason = "mpidev cannot tell the number of objects of a message that is probed, the count is 0"))
public class ProbeObjects
{
    private static final int LARGE = 300_000;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        if(MPI.COMM_WORLD.Rank() == 0)
        {
            MPI.COMM_WORLD.Send(new Object[] {"x", Integer.valueOf(7), new double[] {1.5}, "y"}, 0, 4, MPI.OBJECT, 1, 1);
            MPI.COMM_WORLD.Send(new Object[] {"z", new byte[LARGE], "w"}, 0, 3, MPI.OBJECT, 1, 2);
            MPI.COMM_WORLD.Send(new Object[] {"p", "q"}, 0, 2, MPI.OBJECT, 1, 3);
        }
        else
        {
            Status probed = MPI.COMM_WORLD.Probe(0, 1);

            Check.equal(4, probed.Get_count(MPI.OBJECT), "count of a probed small message of objects");

            Object[] small = new Object[probed.Get_count(MPI.OBJECT)];

            MPI.COMM_WORLD.Recv(small, 0, small.length, MPI.OBJECT, 0, 1);
            Check.equal("y", small[3], "last object of the small message");

            probed = MPI.COMM_WORLD.Probe(0, 2);
            Check.equal(3, probed.Get_count(MPI.OBJECT), "count of a probed large message of objects");

            Object[] large = new Object[probed.Get_count(MPI.OBJECT)];

            MPI.COMM_WORLD.Recv(large, 0, large.length, MPI.OBJECT, 0, 2);
            Check.equal(LARGE, ((byte[]) large[1]).length, "size of the array in the large message");

            Status polled = null;
            long deadline = System.nanoTime() + 20_000_000_000L;

            while(polled == null && System.nanoTime() < deadline)
                polled = MPI.COMM_WORLD.Iprobe(MPI.ANY_SOURCE, MPI.ANY_TAG);

            Check.that(polled != null, "Iprobe never found a message that was sent");
            Check.equal(2, polled.Get_count(MPI.OBJECT), "count of a message of objects found by Iprobe");
            MPI.COMM_WORLD.Recv(new Object[2], 0, 2, MPI.OBJECT, 0, 3);
        }

        Check.done();
        MPI.Finalize();
    }
}
