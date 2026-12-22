package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIException;
import mpi.Request;

/**
 * What a user gets today from {@code Request.Cancel}, which is documented as not implemented: an {@code MPIException} that
 * says so, at once, and the request is still valid (the message that it waits for is sent and received afterwards). When
 * it is implemented this program is removed together with the {@code knownFailure} of {@link CancelPendingReceive}.
 */
@MpiProgram(np = {1, 2}, timeoutSeconds = 30)
public class CancelNotImplemented
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int[] buffer = new int[1];
        Request request = MPI.COMM_WORLD.Irecv(buffer, 0, 1, MPI.INT, rank, 5);

        try
        {
            request.Cancel();
            Check.fail("Cancel returned: if it is implemented now, remove this program");
        }
        catch(MPIException e)
        {
            Check.that(e.getMessage() != null && e.getMessage().toLowerCase().contains("not implemented"), "the message does not say that it is not implemented: " + e.getMessage());
        }

        MPI.COMM_WORLD.Send(new int[] {9}, 0, 1, MPI.INT, rank, 5);
        request.Wait();
        Check.equal(9L, buffer[0], "the request still works after the failed Cancel");

        Check.done();
        MPI.Finalize();
    }
}
