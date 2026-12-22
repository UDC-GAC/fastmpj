package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Intracomm;
import mpi.MPI;
import mpi.Request;

/**
 * A program that makes many communicators: each one has a context of its own, also the collectives of one of them are kept from the
 * point-to-point operations of every other (MPI-1.1 5.4.2: a communicator is a group and a context). A receive for any source and any tag
 * waits in each of the communicators while a collective runs in every one of them, and none of them may take part of it.
 */
@MpiProgram(np = {4}, timeoutSeconds = 120)
public class CommManyContexts
{
    private static final int COMMUNICATORS = 1100;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        Intracomm[] comms = new Intracomm[COMMUNICATORS];

        for(int i = 0; i < comms.length; i++)
            comms[i] = (Intracomm) MPI.COMM_WORLD.clone();

        int[][] waiting = new int[COMMUNICATORS][1];
        Request[] receives = new Request[COMMUNICATORS];

        for(int i = 0; i < comms.length; i++)
            receives[i] = comms[i].Irecv(waiting[i], 0, 1, MPI.INT, MPI.ANY_SOURCE, MPI.ANY_TAG);

        MPI.COMM_WORLD.Barrier();

        for(int i = 0; i < comms.length; i++)
        {
            int[] value = {me == 0 ? i : -1};

            comms[i].Bcast(value, 0, 1, MPI.INT, 0);
            Check.equal(i, value[0], "Bcast in the communicator " + i);

            int[] sum = new int[1];

            comms[i].Allreduce(new int[] {1}, 0, sum, 0, 1, MPI.INT, MPI.SUM);
            Check.equal(n, sum[0], "Allreduce in the communicator " + i);
        }

        for(int i = 0; i < comms.length; i++)
            Check.that(receives[i].Test() == null, "a collective completed the receive that waits in the communicator " + i);

        // Nobody sends before everybody has checked: the messages that follow are for these receives, and a rank that is late checking would find them completed
        MPI.COMM_WORLD.Barrier();

        // And each receive is for the messages of its own communicator
        Request[] sends = new Request[COMMUNICATORS];
        int next = (me + 1) % n, previous = (me + n - 1) % n;

        for(int i = 0; i < comms.length; i++)
            sends[i] = comms[i].Isend(new int[] {i}, 0, 1, MPI.INT, next, 0);

        Request.Waitall(receives);
        Request.Waitall(sends);

        for(int i = 0; i < comms.length; i++)
            Check.equal(i, waiting[i][0], "the message of the communicator " + i + " from the rank " + previous);

        Check.done();
        MPI.Finalize();
    }
}
