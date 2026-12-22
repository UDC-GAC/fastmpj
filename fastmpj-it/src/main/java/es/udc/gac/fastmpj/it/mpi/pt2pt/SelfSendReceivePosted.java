package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * A process that posts a receive and then sends to itself, and waits for its send before it waits for the receive. It is right, because the
 * receive is there: the send completes when it matches it. It is checked for ints and for objects (a message of objects is two messages in
 * ibvdev and mpidev, the size and the data, and the receive of the data is posted when the process waits or tests), with the four modes of send.
 */
@MpiProgram(np = {1, 2}, timeoutSeconds = 60)
public class SelfSendReceivePosted
{
    private static final String[] MODES = {"Isend", "Issend", "Send", "Ssend"};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();

        for(Datatype type : new Datatype[] {MPI.INT, MPI.OBJECT})
            for(int mode = 0; mode < MODES.length; mode++)
            {
                String name = MODES[mode] + " to itself of " + Values.name(type) + " with the receive posted first";
                int tag = 10 + mode;
                Object message = Values.make(type, 5, rank + 50 + mode);
                Object room = Values.blank(type, 5);
                Request receive = MPI.COMM_WORLD.Irecv(room, 0, 5, type, rank, tag);

                if(mode == 0)
                    MPI.COMM_WORLD.Isend(message, 0, 5, type, rank, tag).Wait();
                else if(mode == 1)
                    MPI.COMM_WORLD.Issend(message, 0, 5, type, rank, tag).Wait();
                else if(mode == 2)
                    MPI.COMM_WORLD.Send(message, 0, 5, type, rank, tag);
                else
                    MPI.COMM_WORLD.Ssend(message, 0, 5, type, rank, tag);

                Status received = receive.Wait();

                Check.equal(5L, received.Get_count(type), "count of " + name);
                Values.equal(type, message, 0, room, 0, 5, name);
            }

        Check.done();
        MPI.Finalize();
    }
}
