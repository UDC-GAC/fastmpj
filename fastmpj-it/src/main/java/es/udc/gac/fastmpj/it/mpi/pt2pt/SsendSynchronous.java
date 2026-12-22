package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.Request;

/**
 * Synchronous mode (MPI-1.1 3.4): a synchronous send completes only when the matching receive has started, even for a
 * tiny message that any library would send at once in standard mode. {@code Ssend} does not return while the receiver
 * waits 300 ms before it receives, and an {@code Issend} is not complete before the receiver posts the receive (the
 * receiver is blocked waiting for a message that the sender sends after it has tested) and is when it has.
 */
@MpiProgram(np = {2, 4})
public class SsendSynchronous
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        // Ssend: the receive starts 300 ms late
        MPI.COMM_WORLD.Barrier();

        if(rank % 2 == 0)
        {
            double start = MPI.Wtime();

            MPI.COMM_WORLD.Ssend(new int[] {42}, 0, 1, MPI.INT, peer, 1);

            double elapsed = MPI.Wtime() - start;

            Check.that(elapsed >= 0.25, "Ssend of an int returned after " + elapsed + " s, but the receive started 0.3 s later");
        }
        else
        {
            Thread.sleep(300);

            int[] value = new int[1];

            MPI.COMM_WORLD.Recv(value, 0, 1, MPI.INT, peer, 1);
            Check.equal(42, value[0], "value of the synchronous send");
        }

        // Issend: not complete until the receive is posted
        if(rank % 2 == 0)
        {
            Request request = MPI.COMM_WORLD.Issend(new int[] {43}, 0, 1, MPI.INT, peer, 2);

            Check.that(request.Test() == null, "an Issend is complete before the receiver has posted the receive");
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 3);
            request.Wait();
        }
        else
        {
            int[] go = new int[1], value = new int[1];

            MPI.COMM_WORLD.Recv(go, 0, 1, MPI.INT, peer, 3);
            MPI.COMM_WORLD.Recv(value, 0, 1, MPI.INT, peer, 2);
            Check.equal(43, value[0], "value of the nonblocking synchronous send");
        }

        Check.done();
        MPI.Finalize();
    }
}
