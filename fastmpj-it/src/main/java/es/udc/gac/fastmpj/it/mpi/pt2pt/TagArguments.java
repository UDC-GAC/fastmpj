package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.MPIErrTag;
import mpi.MPIException;
import mpi.Request;
import mpi.Status;

/**
 * The tag of a message (MPI-1.3 3.2.2): a value from 0 to {@code MPI.TAG_UB} (the value of the attribute, 32767 or more), and a receive or a probe also takes {@code MPI.ANY_TAG}. Any other tag is
 * an {@code MPIErrTag}, thrown before anything is sent or posted by every operation that takes one: the eight send modes, {@code Recv}, {@code Irecv}, {@code Probe}, {@code Iprobe} and
 * both tags of {@code Sendrecv} and {@code Sendrecv_replace} (a {@code Sendrecv} with a tag that is wrong has not posted its receive). {@code MPI.ANY_TAG} is not a tag for a send. The two ends of the range are good tags, and a message with each of them arrives.
 */
@MpiProgram(np = {2}, timeoutSeconds = 60)
public class TagArguments
{
    private interface Call
    {
        void run(int tag, int peer) throws Exception;
    }

    private static final String[] NAMES = {"Send", "Ssend", "Rsend", "Bsend", "Isend", "Issend", "Irsend", "Ibsend", "Recv", "Irecv", "Probe", "Iprobe", "Sendrecv (send tag)",
            "Sendrecv (receive tag)", "Sendrecv_replace (send tag)", "Sendrecv_replace (receive tag)"};

    /** Whether the operation takes MPI.ANY_TAG: the receives and the probes, and the receive side of Sendrecv */
    private static final boolean[] ANY = {false, false, false, false, false, false, false, false, true, true, true, true, false, true, false, true};

    private static Call[] calls()
    {
        int[] data = new int[4];

        return new Call[] {(t, p) -> MPI.COMM_WORLD.Send(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Ssend(data, 0, 1, MPI.INT, p, t),
                (t, p) -> MPI.COMM_WORLD.Rsend(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Bsend(data, 0, 1, MPI.INT, p, t),
                (t, p) -> MPI.COMM_WORLD.Isend(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Issend(data, 0, 1, MPI.INT, p, t),
                (t, p) -> MPI.COMM_WORLD.Irsend(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Ibsend(data, 0, 1, MPI.INT, p, t),
                (t, p) -> MPI.COMM_WORLD.Recv(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Irecv(data, 0, 1, MPI.INT, p, t), (t, p) -> MPI.COMM_WORLD.Probe(p, t),
                (t, p) -> MPI.COMM_WORLD.Iprobe(p, t), (t, p) -> MPI.COMM_WORLD.Sendrecv(data, 0, 1, MPI.INT, p, t, new int[1], 0, 1, MPI.INT, p, 7),
                (t, p) -> MPI.COMM_WORLD.Sendrecv(data, 0, 1, MPI.INT, p, 8, new int[1], 0, 1, MPI.INT, p, t),
                (t, p) -> MPI.COMM_WORLD.Sendrecv_replace(new int[1], 0, 1, MPI.INT, p, t, p, 9), (t, p) -> MPI.COMM_WORLD.Sendrecv_replace(new int[1], 0, 1, MPI.INT, p, 10, p, t)};
    }

    private static void rejects(String what, Call call, int tag, int peer) throws Exception
    {
        try
        {
            call.run(tag, peer);
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == MPIErrTag.class, what + ": expected MPIErrTag and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }

        Check.fail(what + ": no exception was thrown");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank(), peer = 1 - rank;
        int upper = (Integer) MPI.COMM_WORLD.Attr_get(MPI.TAG_UB);

        Check.that(upper >= 32767, "MPI.TAG_UB is " + upper + ", and MPI-1.3 3.2.2 asks for at least 32767");

        MPI.Buffer_attach(new byte[4096]);

        Call[] calls = calls();
        int[] wrong = {-1, -3, upper + 1, Integer.MAX_VALUE, Integer.MIN_VALUE};

        for(int i = 0; i < calls.length; i++)
        {
            for(int tag : wrong)
                rejects(NAMES[i] + " with the tag " + tag, calls[i], tag, peer);

            if(!ANY[i])
                rejects(NAMES[i] + " with MPI.ANY_TAG", calls[i], MPI.ANY_TAG, peer);
        }

        // A Sendrecv with a send tag that is wrong has not posted its receive (tag 7 from the peer): if it had, it would take this message and the Recv would never return
        MPI.COMM_WORLD.Send(new int[] {9}, 0, 1, MPI.INT, peer, 7);

        int[] late = new int[1];

        MPI.COMM_WORLD.Recv(late, 0, 1, MPI.INT, peer, 7);
        Check.equal(9, late[0], "the message that no receive of a failed Sendrecv took");

        // The ends of the range are tags, and MPI.ANY_TAG matches any of them
        int[] valid = {0, upper};

        if(rank == 0)
        {
            for(int tag : valid)
                MPI.COMM_WORLD.Send(new int[] {tag + 1}, 0, 1, MPI.INT, 1, tag);

            MPI.COMM_WORLD.Send(new int[] {5}, 0, 1, MPI.INT, 1, 3);
        }
        else
        {
            for(int tag : valid)
            {
                int[] got = new int[1];
                Status status = MPI.COMM_WORLD.Recv(got, 0, 1, MPI.INT, 0, tag);

                Check.equal(tag + 1, got[0], "the message with the tag " + tag);
                Check.equal(tag, status.tag, "the tag of the message");
            }

            int[] any = new int[1];
            Request request = MPI.COMM_WORLD.Irecv(any, 0, 1, MPI.INT, 0, MPI.ANY_TAG);
            Status status = request.Wait();

            Check.equal(3, status.tag, "the tag of the message that MPI.ANY_TAG received");
            Check.equal(5, any[0], "the message that MPI.ANY_TAG received");
        }

        MPI.Buffer_detach();

        Check.done();
        MPI.Finalize();
    }
}
