package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * A process that sends to itself (MPI-1.1 3.2.1: the destination can be the sender; a nonblocking send makes it
 * safe): the message arrives complete, for a small one and for one large enough to need the rendezvous protocol,
 * with {@code Isend} and a receive, and with {@code Sendrecv}; and one that is shorter than the receive, which
 * changes only the elements that it carries.
 */
@MpiProgram(np = {1, 2, 4}, timeoutSeconds = 120)
public class SelfSend
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();

        for(int n : new int[] {10, 1 << 18})
        {
            int[] source = (int[]) Values.make(MPI.INT, n, rank + n);
            int[] target = new int[n];

            Request sent = MPI.COMM_WORLD.Isend(source, 0, n, MPI.INT, rank, 3);
            Status status = MPI.COMM_WORLD.Recv(target, 0, n, MPI.INT, rank, 3);

            sent.Wait();
            Check.equal(rank, status.source, "source of a message to itself, " + n + " ints");
            Check.equal(n, status.Get_count(MPI.INT), "count of a message to itself, " + n + " ints");
            Check.equal(source, target, "a message to itself, " + n + " ints");

            int[] again = new int[n];

            MPI.COMM_WORLD.Sendrecv(source, 0, n, MPI.INT, rank, 4, again, 0, n, MPI.INT, rank, 4);
            Check.equal(source, again, "Sendrecv with itself, " + n + " ints");
        }

        // A message to itself that is shorter than the receive: only what was sent changes, whichever comes first
        for(boolean receiveFirst : new boolean[] {false, true})
        {
            int[] message = (int[]) Values.make(MPI.INT, 3, rank + 40);
            int[] room = new int[10];
            Status shorter;

            if(receiveFirst)
            {
                Request receive = MPI.COMM_WORLD.Irecv(room, 0, 10, MPI.INT, rank, 6);

                MPI.COMM_WORLD.Isend(message, 0, 3, MPI.INT, rank, 6).Wait();
                shorter = receive.Wait();
            }
            else
            {
                Request sent = MPI.COMM_WORLD.Isend(message, 0, 3, MPI.INT, rank, 6);

                shorter = MPI.COMM_WORLD.Recv(room, 0, 10, MPI.INT, rank, 6);
                sent.Wait();
            }

            Check.equal(3L, shorter.Get_count(MPI.INT), "count of a message to itself shorter than the receive");
            Values.equal(MPI.INT, message, 0, room, 0, 3, "a message to itself shorter than the receive");
            Values.equal(MPI.INT, Values.blank(MPI.INT, 10), 0, room, 3, 7, "what follows a message to itself shorter than the receive");
        }

        Check.done();
        MPI.Finalize();
    }
}
