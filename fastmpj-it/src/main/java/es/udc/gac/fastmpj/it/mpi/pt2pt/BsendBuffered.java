package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.BufferMPI;
import mpi.MPI;
import mpi.Request;

/**
 * Buffered mode (MPI-1.1 3.6): with a buffer attached, {@code Bsend} and {@code Ibsend} complete without waiting for the
 * receive. The sender sends in buffered mode, and only then sends the message that the receiver waits for before it
 * receives the first one, so the buffered send finished while nobody was receiving. The buffer is detached at the end.
 * The buffer that this program attaches is FastMPJ's own {@code BufferMPI(count, datatype)}, whose datatype has to be the one of
 * the messages that are sent with it ({@code BsendByteBuffer} covers the {@code byte[]} of mpiJava 1.2, for any type).
 */
@MpiProgram(np = {2, 4})
public class BsendBuffered
{
    private static final int N = 100;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        MPI.Buffer_attach(new BufferMPI(10 * N, MPI.INT));

        if(rank % 2 == 0)
        {
            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, N, 1), 0, N, MPI.INT, peer, 1);
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 3);

            Request request = MPI.COMM_WORLD.Ibsend(Values.make(MPI.INT, N, 2), 0, N, MPI.INT, peer, 2);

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
