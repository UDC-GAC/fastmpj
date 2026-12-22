package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Cancelling (MPI-1.1 3.8, {@code MPI_CANCEL}, {@code MPI_TEST_CANCELLED}): a receive that nobody matches can be cancelled;
 * after {@code Wait} the status says that it was cancelled and the request is inactive.
 */
@MpiProgram(np = {1, 2}, knownFailure = "Request.Cancel is not implemented (planned for 2.1.0)")
public class CancelPendingReceive
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int[] buffer = new int[4];
        Request request = MPI.COMM_WORLD.Irecv(buffer, 0, 4, MPI.INT, MPI.ANY_SOURCE, 999);

        request.Cancel();

        Status status = request.Wait();

        Check.that(status.Test_cancelled(), "the status of a cancelled receive does not say that it was cancelled");
        Check.that(request.Is_null(), "the request is not inactive after Wait");
        Check.equal(new int[4], buffer, "the buffer of a cancelled receive");

        Check.done();
        MPI.Finalize();
    }
}
