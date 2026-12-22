package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.Status;

/**
 * Blocking send and receive of messages of every size (MPI-1.1 3.2): empty, tiny, and around the sizes where a library
 * changes its protocol (64 KiB, 16 MiB) and far above them, for types of 1, 4 and 8 bytes. Every even rank sends to the
 * next one, and what arrives is what was sent, complete and in order.
 */
@MpiProgram(np = {2, 4}, timeoutSeconds = 120)
public class SendRecvSizes
{
    private static final int[] BYTES = {0, 1, 2, 100, 65535, 65536, 65537, 1 << 20, (16 << 20) + 1, 20 << 20};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;
        Datatype[] types = {MPI.BYTE, MPI.INT, MPI.DOUBLE};
        int[] width = {1, 4, 8};
        int tag = 0;

        for(int t = 0; t < types.length; t++)
            for(int bytes : BYTES)
            {
                int n = bytes / width[t];

                tag++;

                if(rank % 2 == 0)
                    MPI.COMM_WORLD.Send(Values.make(types[t], n, tag), 0, n, types[t], peer, tag);
                else
                {
                    // The receive has room for more than the message, so an empty message has to arrive to be received
                    Object target = Values.blank(types[t], n + 5);
                    Status status = MPI.COMM_WORLD.Recv(target, 0, n + 5, types[t], peer, tag);

                    Values.equal(types[t], Values.make(types[t], n, tag), 0, target, 0, n, n + " elements, " + bytes + " bytes");
                    Values.equal(types[t], Values.blank(types[t], 5), 0, target, n, 5, "what follows the message in the buffer");
                    Check.equal(n, status.Get_count(types[t]), "count in the status of a message of " + bytes + " bytes");
                    Check.equal(peer, status.source, "source of a message of " + bytes + " bytes");
                    Check.equal(tag, status.tag, "tag of a message of " + bytes + " bytes");
                }
            }

        Check.done();
        MPI.Finalize();
    }
}
