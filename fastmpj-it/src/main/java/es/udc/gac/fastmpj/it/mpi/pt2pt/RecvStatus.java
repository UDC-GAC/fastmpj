package es.udc.gac.fastmpj.it.mpi.pt2pt;

import java.util.HashSet;
import java.util.Set;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Status;

/**
 * Wildcards and status (MPI-1.1 3.2.3, 3.2.4, 3.5): rank 0 receives with {@code ANY_SOURCE} and {@code ANY_TAG} the two
 * messages that every other rank sends, and the status says which message it was (source, tag, count) so that the data
 * can be checked; every message arrives once, and the two of one sender arrive in the order in which they were sent.
 */
@MpiProgram(np = {2, 3, 4})
public class RecvStatus
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 3, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        if(rank != 0)
        {
            for(int k = 0; k < 2; k++)
                MPI.COMM_WORLD.Send(Values.make(MPI.INT, rank + k, 10 * rank + k), 0, rank + k, MPI.INT, 0, 10 * rank + k);
        }
        else
        {
            Set<Integer> seen = new HashSet<>();
            int[] lastOfSender = new int[size];

            for(int i = 0; i < 2 * (size - 1); i++)
            {
                int[] buffer = new int[2 * size];
                Status status = MPI.COMM_WORLD.Recv(buffer, 0, buffer.length, MPI.INT, MPI.ANY_SOURCE, MPI.ANY_TAG);
                int source = status.source, k = status.tag - 10 * source;

                Check.that(source >= 1 && source < size, "the source in the status is " + source);
                Check.that(k == 0 || k == 1, "the tag " + status.tag + " is not one that rank " + source + " sends");
                Check.that(seen.add(status.tag), "the message with tag " + status.tag + " arrived twice");
                Check.equal(source + k, status.Get_count(MPI.INT), "count in the status of the message with tag " + status.tag);
                Values.equal(MPI.INT, Values.make(MPI.INT, source + k, status.tag), 0, buffer, 0, source + k, "data of the message with tag " + status.tag);
                Check.that(k >= lastOfSender[source], "the messages of rank " + source + " arrived out of order");
                lastOfSender[source] = k;
            }

            Check.equal(2L * (size - 1), seen.size(), "number of different messages received");
        }

        Check.done();
        MPI.Finalize();
    }
}
