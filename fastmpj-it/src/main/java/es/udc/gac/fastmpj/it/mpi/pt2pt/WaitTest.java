package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Completion of one nonblocking operation (MPI-1.1 3.7.3, 3.7.4): {@code Wait} blocks until the operation is complete and
 * leaves the request inactive; on an inactive request it returns at once with an empty status; {@code Test} returns
 * {@code null} while the operation is not complete and the status when it is; {@code Get_status} tells the same
 * without making the request inactive. Every even rank exchanges messages with the next one.
 */
@MpiProgram(np = {2, 4})
public class WaitTest
{
    private static final int N = 100;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        // Isend and Irecv in both directions, receives posted first
        int[] in = new int[N];
        Request receive = MPI.COMM_WORLD.Irecv(in, 0, N, MPI.INT, peer, 1);
        Request send = MPI.COMM_WORLD.Isend(Values.make(MPI.INT, N, rank), 0, N, MPI.INT, peer, 1);
        Status sent = send.Wait();
        Status received = receive.Wait();

        Check.that(sent != null && received != null, "Wait returned null");
        Check.equal(peer, received.source, "source of the received message");
        Check.equal(1L, received.tag, "tag of the received message");
        Check.equal(N, received.Get_count(MPI.INT), "count of the received message");
        Check.equal(Values.make(MPI.INT, N, peer), in, "data of the exchange");
        Check.that(send.Is_null() && receive.Is_null(), "the requests are not inactive after Wait");

        // Wait on an inactive request returns at once with an empty status
        Status empty = receive.Wait();

        Check.that(empty != null, "Wait on an inactive request returned null");
        Check.equal(0L, empty.Get_count(MPI.INT), "count of the status of an inactive request");

        // Test: the message does not exist until the sender has finished sleeping
        int[] late = new int[1];

        if(rank % 2 == 1)
        {
            Request request = MPI.COMM_WORLD.Irecv(late, 0, 1, MPI.INT, peer, 2);

            Check.that(request.Test() == null, "Test returned a status before the message was sent");
            Check.that(request.Get_status() == null, "Get_status returned a status before the message was sent");
            Check.that(!request.Is_null(), "the request is inactive before the message was sent");

            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 3);

            Status status = null;
            long deadline = System.nanoTime() + 20_000_000_000L;

            while(status == null && System.nanoTime() < deadline)
                status = request.Test();

            Check.that(status != null, "Test never returned the status of a message that was sent");
            Check.equal(77, late[0], "value received");
            Check.equal(peer, status.source, "source in the status of Test");
            Check.equal(2L, status.tag, "tag in the status of Test");
            Check.that(request.Is_null(), "the request is not inactive after a Test that returned the status");
        }
        else
        {
            int[] go = new int[1];

            MPI.COMM_WORLD.Recv(go, 0, 1, MPI.INT, peer, 3);
            MPI.COMM_WORLD.Send(new int[] {77}, 0, 1, MPI.INT, peer, 2);
        }

        // Get_status does not make the request inactive; Wait then returns the same status
        int[] again = new int[1];

        if(rank % 2 == 1)
        {
            Request request = MPI.COMM_WORLD.Irecv(again, 0, 1, MPI.INT, peer, 4);
            Status peeked = null;
            long deadline = System.nanoTime() + 20_000_000_000L;

            while(peeked == null && System.nanoTime() < deadline)
                peeked = request.Get_status();

            Check.that(peeked != null, "Get_status never returned the status of a message that was sent");
            Check.that(!request.Is_null(), "Get_status made the request inactive");

            Status waited = request.Wait();

            Check.equal(peeked.source, waited.source, "source in Get_status and in Wait");
            Check.equal(peeked.tag, waited.tag, "tag in Get_status and in Wait");
            Check.equal(78, again[0], "value received");
            Check.that(request.Is_null(), "the request is not inactive after Wait");
        }
        else
            MPI.COMM_WORLD.Send(new int[] {78}, 0, 1, MPI.INT, peer, 4);

        Check.done();
        MPI.Finalize();
    }
}
