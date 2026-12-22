package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIException;

/**
 * Error handlers (MPI-1.3 7.2, {@code MPI_ERRHANDLER_SET}, {@code MPI_ERRHANDLER_GET}; mpiJava 1.2 8.2, instance methods of {@code Comm}):
 * the error handler that is set for a communicator is the one that is returned afterwards, it belongs to that communicator only, and the
 * predefined ones are different from each other. FastMPJ differs from the standard in the default, which is {@code ERRORS_RETURN}: the
 * error is an exception that the caller can catch.
 */
@MpiProgram(np = {1, 2})
public class ErrhandlerSetGet
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        Check.that(MPI.ERRORS_ARE_FATAL != MPI.ERRORS_RETURN, "the predefined error handlers are the same object");

        Check.that(MPI.COMM_WORLD.Errorhandler_get() == MPI.ERRORS_RETURN, "the default of COMM_WORLD is not ERRORS_RETURN");
        Check.that(MPI.COMM_SELF.Errorhandler_get() == MPI.ERRORS_RETURN, "the default of COMM_SELF is not ERRORS_RETURN");

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_ARE_FATAL);
        Check.that(MPI.COMM_WORLD.Errorhandler_get() == MPI.ERRORS_ARE_FATAL, "the error handler that was set is not the one that is returned");
        Check.that(MPI.COMM_SELF.Errorhandler_get() == MPI.ERRORS_RETURN, "setting the error handler of COMM_WORLD changed the one of COMM_SELF");

        MPI.COMM_SELF.Errorhandler_set(MPI.ERRORS_ARE_FATAL);
        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_RETURN);
        Check.that(MPI.COMM_WORLD.Errorhandler_get() == MPI.ERRORS_RETURN, "the error handler that was set is not the one that is returned");
        Check.that(MPI.COMM_SELF.Errorhandler_get() == MPI.ERRORS_ARE_FATAL, "setting the error handler of COMM_WORLD changed the one of COMM_SELF");
        MPI.COMM_SELF.Errorhandler_set(MPI.ERRORS_RETURN);

        try
        {
            MPI.COMM_WORLD.Errorhandler_set(null);
            Check.fail("a null error handler was accepted");
        }
        catch(MPIException e)
        {
            Check.that(MPI.COMM_WORLD.Errorhandler_get() == MPI.ERRORS_RETURN, "a null error handler replaced the one of the communicator");
        }

        Check.done();
        MPI.Finalize();
    }
}
