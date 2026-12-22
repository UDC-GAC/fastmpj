package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIErrArg;
import mpi.MPIException;
import mpi.Prequest;
import mpi.Request;

/**
 * The array of requests that {@code Waitany}, {@code Testany}, {@code Waitall}, {@code Testall}, {@code Waitsome}, {@code Testsome} and {@code Startall} take: a null array is an
 * {@code MPIErrArg}, and an array whose elements are null or inactive is not an error (mpiJava 1.2 3.7: "the array of requests may contain inactive requests"; the null elements are
 * treated as inactive ones).
 */
@MpiProgram(np = {1})
public class RequestArguments
{
    private interface Call
    {
        void run() throws Exception;
    }

    private static void rejects(String what, Call call) throws Exception
    {
        try
        {
            call.run();
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == MPIErrArg.class, what + ": expected MPIErrArg and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }

        Check.fail(what + ": no exception was thrown");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(1);

        rejects("Waitany with a null array", () -> Request.Waitany(null));
        rejects("Testany with a null array", () -> Request.Testany(null));
        rejects("Waitall with a null array", () -> Request.Waitall(null));
        rejects("Testall with a null array", () -> Request.Testall(null));
        rejects("Waitsome with a null array", () -> Request.Waitsome(null));
        rejects("Testsome with a null array", () -> Request.Testsome(null));
        rejects("Startall with a null array", () -> Prequest.Startall(null));

        Request[] nothing = {null, MPI.REQUEST_NULL};

        Check.equal(MPI.UNDEFINED, Request.Waitany(nothing).index, "Waitany of null and inactive requests");
        Check.equal(MPI.UNDEFINED, Request.Testany(nothing).index, "Testany of null and inactive requests");
        Check.equal(2, Request.Waitall(nothing).length, "Waitall of null and inactive requests");
        Check.that(Request.Waitsome(nothing) == null, "Waitsome of null and inactive requests");
        Prequest.Startall(new Prequest[] {null});

        Check.done();
        MPI.Finalize();
    }
}
