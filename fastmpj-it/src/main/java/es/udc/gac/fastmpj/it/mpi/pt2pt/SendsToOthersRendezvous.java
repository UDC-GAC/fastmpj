package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.Request;

/**
 * Every process sends a message that needs the rendezvous protocol to every other one, with its receives posted first, and then waits for its
 * sends before it waits for its receives (or sends with a blocking call). It is right, because every receive is there: a send completes when it
 * matches its receive. It is checked for ints and for objects (a message of objects is two messages in ibvdev and mpidev, the size and the data,
 * and the receive of the data is posted when the process waits or tests for that receive), with a message of more than the default protocol
 * switch limit of every device, 64 KiB: 20000 ints are 80 KB and 20000 strings are more than 200 KB once serialized.
 */
@MpiProgram(np = {2, 3}, timeoutSeconds = 60)
public class SendsToOthersRendezvous
{
    private static final int COUNT = 20000;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(Datatype type : new Datatype[] {MPI.INT, MPI.OBJECT})
        {
            // Isend and Irecv to and from every other process, and the sends are waited for first
            Object[] room = new Object[size];
            Request[] receives = new Request[size];
            Request[] sends = new Request[size];

            for(int other = 0; other < size; other++)
            {
                if(other == rank)
                    continue;

                room[other] = Values.blank(type, COUNT);
                receives[other] = MPI.COMM_WORLD.Irecv(room[other], 0, COUNT, type, other, 20);
            }

            for(int other = 0; other < size; other++)
                if(other != rank)
                    sends[other] = MPI.COMM_WORLD.Isend(Values.make(type, COUNT, 100 * rank + other), 0, COUNT, type, other, 20);

            for(int other = 0; other < size; other++)
                if(other != rank)
                    sends[other].Wait();

            for(int other = 0; other < size; other++)
                if(other != rank)
                {
                    receives[other].Wait();
                    Values.equal(type, Values.make(type, COUNT, 100 * other + rank), 0, room[other], 0, COUNT,
                            "Isend waited for first, " + Values.name(type) + " from " + other + " to " + rank);
                }

            // The same with a blocking send after the receives
            for(int other = 0; other < size; other++)
            {
                if(other == rank)
                    continue;

                room[other] = Values.blank(type, COUNT);
                receives[other] = MPI.COMM_WORLD.Irecv(room[other], 0, COUNT, type, other, 21);
            }

            for(int other = 0; other < size; other++)
                if(other != rank)
                    MPI.COMM_WORLD.Send(Values.make(type, COUNT, 100 * rank + other + 7), 0, COUNT, type, other, 21);

            for(int other = 0; other < size; other++)
                if(other != rank)
                {
                    receives[other].Wait();
                    Values.equal(type, Values.make(type, COUNT, 100 * other + rank + 7), 0, room[other], 0, COUNT,
                            "Send after the receives, " + Values.name(type) + " from " + other + " to " + rank);
                }
        }

        Check.done();
        MPI.Finalize();
    }
}
