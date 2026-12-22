package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.Prequest;
import mpi.Request;
import mpi.Status;

/**
 * The source of a message is a rank of the communicator that it is received in (MPI-1.1 3.2.5, 3.8): in a communicator that
 * is not {@code COMM_WORLD}, for example one with the processes in another order, the status of a receive from any source,
 * of a probe, of a wait or a test, of a persistent request and of a {@code Sendrecv} has the rank in that communicator, and
 * not the one in the world. A message to a rank that the communicator does not have is an error.
 */
@MpiProgram(np = {4, 6})
public class CommStatusSource
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        int[] backwards = Members.reversed(Members.all(n));
        Intracomm reversed = MPI.COMM_WORLD.Create(MPI.COMM_WORLD.Group().Incl(backwards));
        Intracomm parity = MPI.COMM_WORLD.Split(me % 2, -me);

        run("the processes backwards", reversed);
        run("the processes of a parity, backwards", parity);

        Check.done();
        MPI.Finalize();
    }

    private static void run(String what, Intracomm comm) throws Exception
    {
        int s = comm.Size();
        int rank = comm.Rank();
        int next = (rank + 1) % s, previous = (rank + s - 1) % s;
        int[] out = {rank};

        // Each of the ways to receive from any source, in its own round: the neighbour sends to the next one
        int[] in = new int[1];

        Request sent = comm.Isend(out, 0, 1, MPI.INT, next, 1);
        Status status = comm.Recv(in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 1);

        source(what + ": Recv", previous, status, in);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 2);
        status = comm.Probe(MPI.ANY_SOURCE, 2);
        Check.equal(previous, status.source, what + ": the source of Probe");
        comm.Recv(in, 0, 1, MPI.INT, previous, 2);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 3);

        do
            status = comm.Iprobe(MPI.ANY_SOURCE, 3);
        while(status == null);

        Check.equal(previous, status.source, what + ": the source of Iprobe");
        comm.Recv(in, 0, 1, MPI.INT, previous, 3);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 4);
        status = comm.Irecv(in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 4).Wait();
        source(what + ": Irecv and Wait", previous, status, in);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 5);

        Request receive = comm.Irecv(in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 5);

        do
            status = receive.Test();
        while(status == null);

        source(what + ": Irecv and Test", previous, status, in);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 6);

        Request[] receives = {comm.Irecv(in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 6)};
        Status[] statuses = Request.Waitall(receives);

        source(what + ": Waitall", previous, statuses[0], in);
        sent.Wait();

        sent = comm.Isend(out, 0, 1, MPI.INT, next, 7);

        Prequest persistent = comm.Recv_init(in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 7);

        persistent.Start();
        source(what + ": a persistent request", previous, persistent.Wait(), in);
        sent.Wait();

        status = comm.Sendrecv(out, 0, 1, MPI.INT, next, 8, in, 0, 1, MPI.INT, MPI.ANY_SOURCE, 8);
        source(what + ": Sendrecv", previous, status, in);

        final int size = s;

        Members.rejects(what + ": Send to the rank that is the size of the communicator", () -> comm.Send(out, 0, 1, MPI.INT, size, 9));
        Members.rejects(what + ": Recv from the rank that is the size of the communicator", () -> comm.Recv(new int[1], 0, 1, MPI.INT, size, 9));
        Members.rejects(what + ": Isend to the rank that is the size of the communicator", () -> comm.Isend(out, 0, 1, MPI.INT, size, 9));
        Members.rejects(what + ": Iprobe from the rank that is the size of the communicator", () -> comm.Iprobe(size, 9));

        Comm.Compare(comm, comm);
    }

    private static void source(String what, int expected, Status status, int[] received)
    {
        Check.equal(expected, status.source, what + ": the source in the status");
        Check.equal(expected, received[0], what + ": the message");
    }
}
