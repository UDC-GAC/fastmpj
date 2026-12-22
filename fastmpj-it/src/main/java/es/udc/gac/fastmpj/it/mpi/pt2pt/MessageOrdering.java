package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Order of messages (MPI-1.1 3.5): two messages from the same sender to the same receiver that match the same receive
 * are received in the order in which they were sent, whatever their size and whether they were sent with {@code Send}
 * or {@code Isend}: a long series of small ones, with two alternating tags and a wildcard, and a message so large that
 * it needs the rendezvous protocol followed by a small one.
 */
@MpiProgram(np = {2, 4}, timeoutSeconds = 120)
public class MessageOrdering
{
    private static final int SERIES = 200, BIG = 1 << 20;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        // A series on one tag
        if(rank % 2 == 0)
            for(int i = 0; i < SERIES; i++)
                MPI.COMM_WORLD.Send(new int[] {i}, 0, 1, MPI.INT, peer, 5);
        else
            for(int i = 0; i < SERIES; i++)
            {
                int[] value = new int[1];

                MPI.COMM_WORLD.Recv(value, 0, 1, MPI.INT, peer, 5);
                Check.equal(i, value[0], "message number " + i + " of the series with one tag");
            }

        // A series on two tags received with a wildcard: the order is the order of sending, whatever the tag
        if(rank % 2 == 0)
            for(int i = 0; i < SERIES; i++)
                MPI.COMM_WORLD.Send(new int[] {i}, 0, 1, MPI.INT, peer, 1 + i % 2);
        else
            for(int i = 0; i < SERIES; i++)
            {
                int[] value = new int[1];
                Status status = MPI.COMM_WORLD.Recv(value, 0, 1, MPI.INT, peer, MPI.ANY_TAG);

                Check.equal(i, value[0], "message number " + i + " of the series with two tags");
                Check.equal(1 + i % 2, status.tag, "tag of message number " + i);
            }

        // A large message and then a small one with the same tag, both nonblocking: the large one is the first
        if(rank % 2 == 0)
        {
            Request[] sent = {MPI.COMM_WORLD.Isend(Values.make(MPI.BYTE, BIG, 1), 0, BIG, MPI.BYTE, peer, 7),
                    MPI.COMM_WORLD.Isend(Values.make(MPI.BYTE, 10, 2), 0, 10, MPI.BYTE, peer, 7)};

            Request.Waitall(sent);
        }
        else
        {
            byte[] first = new byte[BIG], second = new byte[BIG];
            Status one = MPI.COMM_WORLD.Recv(first, 0, BIG, MPI.BYTE, peer, 7);
            Status two = MPI.COMM_WORLD.Recv(second, 0, BIG, MPI.BYTE, peer, 7);

            Check.equal(BIG, one.Get_count(MPI.BYTE), "the first message received, sent first, is the large one");
            Check.equal(10, two.Get_count(MPI.BYTE), "the second message received is the small one");
            Values.equal(MPI.BYTE, Values.make(MPI.BYTE, BIG, 1), 0, first, 0, BIG, "the large message");
            Values.equal(MPI.BYTE, Values.make(MPI.BYTE, 10, 2), 0, second, 0, 10, "the small message");
        }

        Check.done();
        MPI.Finalize();
    }
}
