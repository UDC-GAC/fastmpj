package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.BufferMPI;
import mpi.MPI;
import mpi.Prequest;
import mpi.Request;
import mpi.Status;

/**
 * The null process (MPI-1.1 3.11, {@code MPI_PROC_NULL}): a send to it completes at once in every mode, and a receive
 * from it completes at once leaving the buffer as it was, with {@code source = PROC_NULL}, {@code tag = ANY_TAG} and
 * a count of 0. The same holds for the nonblocking operations, for persistent requests and for each half of
 * {@code Sendrecv} and {@code Sendrecv_replace} (the other half is a real message). Nothing is sent to anybody:
 * with two processes, the other one receives only the messages that were really sent to it.
 */
@MpiProgram(np = {1, 2}, timeoutSeconds = 30)
public class ProcNull
{
    private static void emptyStatus(Status status, String what) throws Exception
    {
        Check.that(status != null, what + ": no status");
        Check.equal(MPI.PROC_NULL, status.source, what + ": source in the status");
        Check.equal(MPI.ANY_TAG, status.tag, what + ": tag in the status");
        Check.equal(0L, status.Get_count(MPI.INT), what + ": count in the status");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(1, 2);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();
        int peer = rank ^ 1;
        int[] out = {1, 2, 3};

        // Sends of every mode, blocking and not (with a buffer attached, for the buffered ones)
        MPI.Buffer_attach(new BufferMPI(100, MPI.INT));
        MPI.COMM_WORLD.Send(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0);
        MPI.COMM_WORLD.Ssend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0);
        MPI.COMM_WORLD.Rsend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0);
        MPI.COMM_WORLD.Bsend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0);
        MPI.COMM_WORLD.Isend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0).Wait();
        MPI.COMM_WORLD.Issend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0).Wait();
        MPI.COMM_WORLD.Irsend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0).Wait();
        MPI.COMM_WORLD.Ibsend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0).Wait();
        MPI.Buffer_detach();

        // A nonblocking send to the null process is complete at once, and the request is inactive after Test
        Request sent = MPI.COMM_WORLD.Isend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 0);

        Check.that(sent.Test() != null, "an Isend to PROC_NULL is not complete");
        Check.that(sent.Is_null(), "the request of an Isend to PROC_NULL is not inactive after Test");

        // Receives
        int[] in = {7, 7, 7};

        emptyStatus(MPI.COMM_WORLD.Recv(in, 0, 3, MPI.INT, MPI.PROC_NULL, 5), "Recv");
        Check.equal(new int[] {7, 7, 7}, in, "the buffer after a receive from PROC_NULL");

        Request request = MPI.COMM_WORLD.Irecv(in, 0, 3, MPI.INT, MPI.PROC_NULL, 5);
        Status polled = request.Test();

        emptyStatus(polled, "Irecv and Test");
        Check.that(request.Is_null(), "the request of an Irecv from PROC_NULL is not inactive after Test");
        Check.equal(new int[] {7, 7, 7}, in, "the buffer after an Irecv from PROC_NULL");

        Request[] both = {MPI.COMM_WORLD.Irecv(in, 0, 3, MPI.INT, MPI.PROC_NULL, 5), MPI.COMM_WORLD.Isend(out, 0, 3, MPI.INT, MPI.PROC_NULL, 5)};
        Status[] statuses = Request.Waitall(both);

        emptyStatus(statuses[0], "Waitall, the receive");
        Check.that(both[0].Is_null() && both[1].Is_null(), "the requests are not inactive after Waitall");

        // Persistent requests
        Prequest persistentSend = MPI.COMM_WORLD.Send_init(out, 0, 3, MPI.INT, MPI.PROC_NULL, 6);
        Prequest persistentRecv = MPI.COMM_WORLD.Recv_init(in, 0, 3, MPI.INT, MPI.PROC_NULL, 6);

        for(int round = 0; round < 2; round++)
        {
            persistentSend.Start();
            persistentRecv.Start();
            persistentSend.Wait();
            emptyStatus(persistentRecv.Wait(), "persistent receive, round " + round);
        }

        Check.equal(new int[] {7, 7, 7}, in, "the buffer after persistent receives from PROC_NULL");

        // Each half of Sendrecv
        emptyStatus(MPI.COMM_WORLD.Sendrecv(out, 0, 3, MPI.INT, MPI.PROC_NULL, 1, in, 0, 3, MPI.INT, MPI.PROC_NULL, 1), "Sendrecv with both PROC_NULL");
        Check.equal(new int[] {7, 7, 7}, in, "the buffer after a Sendrecv with PROC_NULL");

        int[] replaced = {4, 5, 6};

        emptyStatus(MPI.COMM_WORLD.Sendrecv_replace(replaced, 0, 3, MPI.INT, MPI.PROC_NULL, 1, MPI.PROC_NULL, 1), "Sendrecv_replace with both PROC_NULL");
        Check.equal(new int[] {4, 5, 6}, replaced, "the buffer after a Sendrecv_replace with PROC_NULL");

        if(size == 2)
        {
            if(rank == 0)
            {
                // Sends to nobody, receives the real message of the other one
                int[] got = new int[3];
                Status status = MPI.COMM_WORLD.Sendrecv(out, 0, 3, MPI.INT, MPI.PROC_NULL, 1, got, 0, 3, MPI.INT, peer, 2);

                Check.equal(peer, status.source, "source of the real half of the Sendrecv");
                Check.equal(new int[] {10, 20, 30}, got, "data of the real half of the Sendrecv");

                // And the other way: sends for real, receives from nobody
                MPI.COMM_WORLD.Recv(got, 0, 3, MPI.INT, peer, 3);
                Check.equal(new int[] {1, 2, 3}, got, "data of the Sendrecv that sent for real");
            }
            else
            {
                MPI.COMM_WORLD.Send(new int[] {10, 20, 30}, 0, 3, MPI.INT, peer, 2);

                int[] none = {7, 7, 7};

                emptyStatus(MPI.COMM_WORLD.Sendrecv(out, 0, 3, MPI.INT, peer, 3, none, 0, 3, MPI.INT, MPI.PROC_NULL, 1), "Sendrecv that receives from PROC_NULL");
                Check.equal(new int[] {7, 7, 7}, none, "the buffer of the half that receives from PROC_NULL");
            }

            // Nothing that was sent to PROC_NULL reached the other process
            Check.that(MPI.COMM_WORLD.Iprobe(MPI.ANY_SOURCE, MPI.ANY_TAG) == null, "a message that was sent to PROC_NULL arrived to the other process");
        }

        Check.done();
        MPI.Finalize();
    }
}
