package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Request;

/**
 * Ready mode (MPI-1.1 3.4): {@code Rsend} and {@code Irsend} may only be called when the matching receive is already
 * posted, which the receiver tells with a message after it has posted it. The data arrive complete.
 */
@MpiProgram(np = {2, 4})
public class RsendReady
{
    private static final int N = 1000;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        for(int round = 0; round < 2; round++)
        {
            if(rank % 2 == 0)
            {
                int[] ready = new int[1];

                MPI.COMM_WORLD.Recv(ready, 0, 1, MPI.INT, peer, 10 + round);

                if(round == 0)
                    MPI.COMM_WORLD.Rsend(Values.make(MPI.INT, N, 5), 0, N, MPI.INT, peer, round);
                else
                    MPI.COMM_WORLD.Irsend(Values.make(MPI.INT, N, 6), 0, N, MPI.INT, peer, round).Wait();
            }
            else
            {
                int[] data = new int[N];
                Request receive = MPI.COMM_WORLD.Irecv(data, 0, N, MPI.INT, peer, round);

                MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 10 + round);
                receive.Wait();
                Check.equal(Values.make(MPI.INT, N, 5 + round), data, "data of the " + (round == 0 ? "Rsend" : "Irsend"));
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
