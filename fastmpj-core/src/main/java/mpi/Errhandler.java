package mpi;

/**
 * An error handler of a communicator: with {@link MPI#ERRORS_ARE_FATAL} an error aborts the job, and with {@link MPI#ERRORS_RETURN} the method throws the {@link MPIException}.
 */
public class Errhandler
{
    static final int FATAL = 2;
    static final int RETURN = 3;

    int code;

    Errhandler(int code)
    {
        this.code = code;
    }
}
