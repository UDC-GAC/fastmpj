package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Status;

/**
 * Blocking send and receive of every basic type (MPI-1.1 3.2, 3.3; mpiJava 1.2 sections on buffers and offsets): the elements
 * that are sent are the {@code count} that start at {@code offset} of the send array, they arrive at the {@code offset}
 * of the receive array, the rest of that array is not touched, and the status says who sent the message, with which
 * tag and how many elements it has, even if the receive was posted for more. Every even rank sends to the next one.
 */
@MpiProgram(np = {2, 4})
public class SendRecvTypes
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            mpi.Datatype type = Values.TYPES[t];
            int tag = 100 + t;

            if(rank % 2 == 0)
            {
                Object source = Values.make(type, 20, rank + t);

                MPI.COMM_WORLD.Send(source, 3, 7, type, peer, tag);
            }
            else
            {
                Object target = Values.blank(type, 30);
                Status status = MPI.COMM_WORLD.Recv(target, 5, 10, type, peer, tag);
                Object source = Values.make(type, 20, peer + t);

                Values.equal(type, source, 3, target, 5, 7, "the 7 elements sent from offset 3 arrive at offset 5");
                Values.equal(type, Values.blank(type, 30), 0, target, 0, 5, "before the offset of the receive");
                Values.equal(type, Values.blank(type, 30), 12, target, 12, 18, "after the elements received");
                Check.equal(peer, status.source, Values.name(type) + ": source in the status");
                Check.equal(tag, status.tag, Values.name(type) + ": tag in the status");
                Check.equal(7L, status.Get_count(type), Values.name(type) + ": count in the status (the receive was posted for 10)");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
