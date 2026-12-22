package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Status;

/**
 * Probing for messages (MPI-1.1 3.8): {@code Iprobe} returns {@code null} when there is no message that matches and
 * the status when there is one; {@code Probe} waits for it; neither receives it (probing twice gives the same status),
 * and the status says how large the buffer has to be, so that a receive of exactly that size gets the message. Wildcards
 * work. Every odd rank probes for what the previous even one sends.
 */
@MpiProgram(np = {2, 4})
public class ProbeIprobe
{
    private static final int N = 1234;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        if(rank % 2 == 1)
        {
            Check.that(MPI.COMM_WORLD.Iprobe(peer, 9) == null, "Iprobe found a message before it was sent");
            Check.that(MPI.COMM_WORLD.Iprobe(MPI.ANY_SOURCE, MPI.ANY_TAG) == null, "Iprobe with wildcards found a message before it was sent");

            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 1);

            Status probed = MPI.COMM_WORLD.Probe(MPI.ANY_SOURCE, MPI.ANY_TAG);

            Check.equal(peer, probed.source, "source in the status of Probe");
            Check.equal(9L, probed.tag, "tag in the status of Probe");
            Check.equal(N, probed.Get_count(MPI.INT), "count in the status of Probe");

            // Nothing was received: probing again gives the same message, and a message with another tag is not matched
            Status again = MPI.COMM_WORLD.Iprobe(peer, 9);

            Check.that(again != null, "Iprobe did not find the message that Probe found");
            Check.equal(N, again.Get_count(MPI.INT), "count in the status of Iprobe");
            Check.that(MPI.COMM_WORLD.Iprobe(peer, 10) == null, "Iprobe with another tag found the message");

            int[] buffer = new int[probed.Get_count(MPI.INT)];
            Status received = MPI.COMM_WORLD.Recv(buffer, 0, buffer.length, MPI.INT, probed.source, probed.tag);

            Check.equal(Values.make(MPI.INT, N, peer), buffer, "data of the message that was probed");
            Check.equal(N, received.Get_count(MPI.INT), "count in the status of the receive");
            Check.that(MPI.COMM_WORLD.Iprobe(peer, 9) == null, "Iprobe found the message after it was received");

            // Iprobe until the second message arrives
            Status polled = null;
            long deadline = System.nanoTime() + 20_000_000_000L;

            while(polled == null && System.nanoTime() < deadline)
                polled = MPI.COMM_WORLD.Iprobe(peer, 11);

            Check.that(polled != null, "Iprobe never found a message that was sent");
            MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, peer, 11);
        }
        else
        {
            int[] go = new int[1];

            MPI.COMM_WORLD.Recv(go, 0, 1, MPI.INT, peer, 1);
            MPI.COMM_WORLD.Send(Values.make(MPI.INT, N, rank), 0, N, MPI.INT, peer, 9);
            MPI.COMM_WORLD.Send(new int[] {5}, 0, 1, MPI.INT, peer, 11);
        }

        Check.done();
        MPI.Finalize();
    }
}
