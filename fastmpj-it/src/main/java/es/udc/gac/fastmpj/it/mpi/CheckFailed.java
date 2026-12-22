package es.udc.gac.fastmpj.it.mpi;

/**
 * A check of a program of the suite failed. The rank that throws it ends with exit code 1 and the runtime aborts the job.
 */
public class CheckFailed extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    public CheckFailed(String message)
    {
        super(message);
    }
}
