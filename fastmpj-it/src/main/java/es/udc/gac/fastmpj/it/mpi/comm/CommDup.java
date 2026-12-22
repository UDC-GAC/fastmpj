package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.Request;

/**
 * {@code MPI_Comm_dup} (MPI-1.1 5.4.2 and 5.6): the copy has the same group and a new context, so a message sent in one
 * communicator is never received in another, however its source and tag look, and nor are the messages of a collective
 * taken by a receive of the point-to-point operations that is waiting, even for any source and any tag.
 */
@MpiProgram(np = {1, 4, 6})
public class CommDup
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();
        int[] everyone = Members.all(n);

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();

        Comms.check("a duplicate of COMM_WORLD", dup, everyone);
        Check.equal(MPI.CONGRUENT, Comm.Compare(MPI.COMM_WORLD, dup), "Compare COMM_WORLD with its duplicate");

        Intracomm twice = (Intracomm) dup.clone();

        Comms.check("a duplicate of a duplicate", twice, everyone);
        Check.equal(MPI.CONGRUENT, Comm.Compare(dup, twice), "Compare a communicator with its duplicate");

        Comms.check("a duplicate of COMM_SELF", (Intracomm) MPI.COMM_SELF.clone(), me);

        Intracomm reversed = MPI.COMM_WORLD.Create(MPI.COMM_WORLD.Group().Incl(Members.reversed(everyone)));
        Comms.check("a duplicate of a communicator in another order", (Intracomm) reversed.clone(), Members.reversed(everyone));

        int next = (me + 1) % n, previous = (me + n - 1) % n;

        // The same source and tag in two communicators: each message is for the receive of its own
        int[] inWorld = new int[1], inDup = new int[1], fromWorld = {1000 + me}, fromDup = {me};

        Request world = MPI.COMM_WORLD.Irecv(inWorld, 0, 1, MPI.INT, previous, 3);

        MPI.COMM_WORLD.Barrier();
        Request sent = dup.Isend(fromDup, 0, 1, MPI.INT, next, 3);

        dup.Recv(inDup, 0, 1, MPI.INT, previous, 3);
        sent.Wait();

        Check.equal(previous, inDup[0], "the message of the duplicate");
        Check.that(world.Test() == null, "a message of the duplicate completed a receive of COMM_WORLD");

        MPI.COMM_WORLD.Barrier();
        MPI.COMM_WORLD.Send(fromWorld, 0, 1, MPI.INT, next, 3);
        world.Wait();
        Check.equal(1000 + previous, inWorld[0], "the message of COMM_WORLD");

        // A receive for any source and any tag takes only what is sent in its communicator
        int[] wild = new int[1];

        Request anyWorld = MPI.COMM_WORLD.Irecv(wild, 0, 1, MPI.INT, MPI.ANY_SOURCE, MPI.ANY_TAG);

        MPI.COMM_WORLD.Barrier();

        // Collectives, with a receive of the world waiting
        int[] value = {me == 0 ? 42 : 0};

        dup.Bcast(value, 0, 1, MPI.INT, 0);
        Check.equal(42, value[0], "Bcast in the duplicate");

        int[] sum = new int[1];

        dup.Allreduce(new int[] {1}, 0, sum, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(n, sum[0], "Allreduce in the duplicate");

        dup.Barrier();

        Intracomm third = (Intracomm) dup.clone();

        Request thirdSent = third.Isend(new int[] {7}, 0, 1, MPI.INT, next, 0);

        third.Recv(inDup, 0, 1, MPI.INT, previous, 0);
        thirdSent.Wait();
        Check.that(anyWorld.Test() == null, "a collective or a message of a duplicate completed a receive of COMM_WORLD for any source and tag");

        MPI.COMM_WORLD.Barrier();
        MPI.COMM_WORLD.Send(new int[] {9}, 0, 1, MPI.INT, next, 5);
        anyWorld.Wait();
        Check.equal(9, wild[0], "the message that the receive for any source and tag takes");

        many(n, me);

        Check.done();
        MPI.Finalize();
    }

    /** Several duplicates, each with its own message with the same source and tag, received in the opposite order. */
    private static void many(int n, int me) throws Exception
    {
        int count = 20;
        Intracomm[] comms = new Intracomm[count];

        for(int i = 0; i < count; i++)
            comms[i] = (Intracomm) MPI.COMM_WORLD.clone();

        int next = (me + 1) % n, previous = (me + n - 1) % n;
        Request[] sends = new Request[count];

        for(int i = 0; i < count; i++)
            sends[i] = comms[i].Isend(new int[] {i * 100 + me}, 0, 1, MPI.INT, next, 1);

        for(int i = count - 1; i >= 0; i--)
        {
            int[] got = new int[1];

            comms[i].Recv(got, 0, 1, MPI.INT, previous, 1);
            Check.equal(i * 100 + previous, got[0], "the message of the duplicate " + i);
        }

        Request.Waitall(sends);
    }
}
