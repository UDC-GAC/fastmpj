package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.Request;

/**
 * Matching by tag (MPI-1.1 3.2.4): a receive takes the message with its tag even if others, sent earlier, are waiting.
 * The sender sends three messages with different tags, and the receiver asks for them in the reverse order. The
 * sends are nonblocking, since with {@code Send} a library that does not buffer would wait for a receive that comes
 * after the one that the other side is waiting in.
 */
@MpiProgram(np = {2, 4})
public class TagMatching
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        if(rank % 2 == 0)
        {
            int[][] values = {{100}, {200}, {300}};
            Request[] sent = new Request[3];

            for(int tag = 1; tag <= 3; tag++)
                sent[tag - 1] = MPI.COMM_WORLD.Isend(values[tag - 1], 0, 1, MPI.INT, peer, tag);

            Request.Waitall(sent);
        }
        else
        {
            for(int tag = 3; tag >= 1; tag--)
            {
                int[] value = new int[1];

                MPI.COMM_WORLD.Recv(value, 0, 1, MPI.INT, peer, tag);
                Check.equal(100 * tag, value[0], "value of the message with tag " + tag);
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
