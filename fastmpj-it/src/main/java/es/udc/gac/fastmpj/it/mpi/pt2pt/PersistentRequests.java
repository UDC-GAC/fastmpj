package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.BufferMPI;
import mpi.MPI;
import mpi.Prequest;
import mpi.Request;

/**
 * Persistent requests (MPI-1.1 3.9): a request created once with {@code Send_init}, {@code Ssend_init}, {@code Bsend_init},
 * {@code Rsend_init} or {@code Recv_init} is started and completed again and again, each time with the contents that
 * the buffer has when it is started; {@code Startall} starts several. Every even rank sends to the next one in each mode
 * (the receiver tells that its receive is started before a ready send), and then all the ranks exchange in a ring
 * with {@code Startall} and {@code Waitall}. A persistent request is never void (mpiJava 1.2 3.7: {@code Is_null} is always false on a {@code Prequest}): it keeps the
 * description of the communication when it is not active, before it is started and after it is completed.
 */
@MpiProgram(np = {2, 4})
public class PersistentRequests
{
    private static final int N = 50, ROUNDS = 3;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();
        int peer = rank ^ 1;

        MPI.Buffer_attach(new BufferMPI(10 * N, MPI.INT));

        String[] modes = {"Send_init", "Ssend_init", "Bsend_init", "Rsend_init"};

        for(int mode = 0; mode < modes.length; mode++)
        {
            int[] data = new int[N], ready = new int[1];

            if(rank % 2 == 0)
            {
                Prequest send = mode == 0 ? MPI.COMM_WORLD.Send_init(data, 0, N, MPI.INT, peer, mode) : mode == 1 ? MPI.COMM_WORLD.Ssend_init(data, 0, N, MPI.INT, peer, mode)
                        : mode == 2 ? MPI.COMM_WORLD.Bsend_init(data, 0, N, MPI.INT, peer, mode) : MPI.COMM_WORLD.Rsend_init(data, 0, N, MPI.INT, peer, mode);

                Check.that(!send.Is_null(), modes[mode] + ": the request is void before it is started");

                for(int round = 0; round < ROUNDS; round++)
                {
                    System.arraycopy(Values.make(MPI.INT, N, 100 * mode + round), 0, data, 0, N);

                    if(mode == 3)
                        MPI.COMM_WORLD.Recv(ready, 0, 1, MPI.INT, peer, 50);

                    send.Start();
                    Check.that(!send.Is_null(), modes[mode] + ": the request is void while it is active, round " + round);
                    send.Wait();
                    Check.that(!send.Is_null(), modes[mode] + ": the request is void after it is completed, round " + round);
                }
            }
            else
            {
                Prequest receive = MPI.COMM_WORLD.Recv_init(data, 0, N, MPI.INT, peer, mode);

                Check.that(!receive.Is_null(), "Recv_init: the request is void before it is started");

                for(int round = 0; round < ROUNDS; round++)
                {
                    receive.Start();

                    if(mode == 3)
                        MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 50);

                    Check.equal(peer, receive.Wait().source, modes[mode] + ": source of round " + round);
                    Check.that(!receive.Is_null(), "Recv_init: the request is void after it is completed, round " + round);
                    Check.equal(Values.make(MPI.INT, N, 100 * mode + round), data, modes[mode] + ": data of round " + round);
                }
            }

            MPI.COMM_WORLD.Barrier();
        }

        // A ring with Startall: a send and a receive started together, the buffer changed between rounds
        int right = (rank + 1) % size, left = (rank + size - 1) % size;
        int[] out = new int[N], in = new int[N];
        Prequest[] both = {MPI.COMM_WORLD.Send_init(out, 0, N, MPI.INT, right, 70), MPI.COMM_WORLD.Recv_init(in, 0, N, MPI.INT, left, 70)};

        for(int round = 0; round < ROUNDS; round++)
        {
            System.arraycopy(Values.make(MPI.INT, N, 1000 * rank + round), 0, out, 0, N);
            Prequest.Startall(both);
            Request.Waitall(both);
            Check.that(!both[0].Is_null() && !both[1].Is_null(), "the requests of the ring are void after Waitall, round " + round);
            Check.equal(Values.make(MPI.INT, N, 1000 * left + round), in, "data of the ring with Startall, round " + round);
        }

        MPI.Buffer_detach();

        Check.done();
        MPI.Finalize();
    }
}
