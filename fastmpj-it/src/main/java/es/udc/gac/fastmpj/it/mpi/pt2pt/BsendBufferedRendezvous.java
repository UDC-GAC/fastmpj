package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.BufferMPI;
import mpi.MPI;
import mpi.Request;

/**
 * As {@link BsendBuffered}, with messages of more than the default protocol switch limit of every device (64 KiB: 20000 ints are 80 KB), so that
 * they need the rendezvous protocol, which only ends when the receiver posts its receive. The completion of a buffered send is local (MPI-1.3
 * 3.7.3): the {@code Wait} of an {@code Ibsend} has to succeed while the receiver has not posted the receive of that message, and the buffer
 * keeps the message until the device has delivered it, so the detach (which waits for it) ends once the receiver has received it.
 */
@MpiProgram(np = {2, 4}, timeoutSeconds = 60)
public class BsendBufferedRendezvous
{
    private static final int N = 20000;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        MPI.Buffer_attach(new BufferMPI(2 * N, MPI.INT));

        if(rank % 2 == 0)
        {
            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, N, 1), 0, N, MPI.INT, peer, 1);
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 3);

            Request request = MPI.COMM_WORLD.Ibsend(Values.make(MPI.INT, N, 2), 0, N, MPI.INT, peer, 2);

            // The receiver does not receive this message before it has the message with tag 4, which is sent after this call
            request.Wait();
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 4);
        }
        else
        {
            int[] go = new int[1], first = new int[N], second = new int[N];

            MPI.COMM_WORLD.Recv(go, 0, 1, MPI.INT, peer, 3);
            MPI.COMM_WORLD.Recv(first, 0, N, MPI.INT, peer, 1);
            MPI.COMM_WORLD.Recv(go, 0, 1, MPI.INT, peer, 4);
            MPI.COMM_WORLD.Recv(second, 0, N, MPI.INT, peer, 2);
            Check.equal(Values.make(MPI.INT, N, 1), first, "message of the Bsend");
            Check.equal(Values.make(MPI.INT, N, 2), second, "message of the Ibsend");
        }

        MPI.Buffer_detach();

        Check.done();
        MPI.Finalize();
    }
}
