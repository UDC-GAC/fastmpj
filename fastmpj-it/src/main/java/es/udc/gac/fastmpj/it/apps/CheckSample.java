package es.udc.gac.fastmpj.it.apps;

import es.udc.gac.fastmpj.it.mpi.Check;
import mpi.MPI;

/**
 * Programs written with {@code Check} that end in each way that the harness has to tell apart; the first argument says which. Run it with two ranks.
 *
 * <ul>
 * <li>{@code pass}: reaches {@code Check.done()}.
 * <li>{@code fail}: rank 1 fails a check while rank 0 is already waiting in the final barrier.
 * <li>{@code wrong-np}: needs 4 processes.
 * <li>{@code silent}: returns without {@code Check.done()}, with exit code 0.
 * <li>{@code twice}: {@code Check.done()} twice.
 * <li>{@code abort5}: {@code Abort(5)}.
 * </ul>
 */
public class CheckSample
{
    public static void main(String[] args) throws Exception
    {
        String[] rest = MPI.Init(args);
        String mode = rest[0];

        switch(mode)
        {
            case "pass":
                Check.processes(2);
                Check.done();
                break;
            case "fail":
                Check.processes(2);

                if(MPI.COMM_WORLD.Rank() == 1)
                    Check.equal(3L, 4L, "count");

                Check.done();
                break;
            case "wrong-np":
                Check.processes(4);
                Check.done();
                break;
            case "silent":
                break;
            case "twice":
                Check.done();
                Check.done();
                break;
            case "abort5":
                MPI.COMM_WORLD.Abort(5);
                break;
            default:
                throw new IllegalArgumentException("Unknown mode <" + mode + ">");
        }

        MPI.Finalize();
    }
}
