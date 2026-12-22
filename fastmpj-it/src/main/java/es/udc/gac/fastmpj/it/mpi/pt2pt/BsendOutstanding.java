package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.BufferMPI;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Request;

/**
 * Several buffered sends that are outstanding at the same time (MPI-1.1 3.6): the buffer that the program attaches is the space where the messages wait until they are
 * delivered, so while the receiver does not receive, each message keeps its own part of it and none overwrites another. Rank 0 attaches room for exactly three messages and sends
 * them with {@code Bsend} and {@code Ibsend} (two are large enough for the rendezvous protocol, in which the device reads the buffer long after the call returns) while rank 1
 * sleeps; rank 1 receives them in the opposite order, so none is received before all are sent. In a second round a fourth message that is longer than what is left of the buffer is
 * an error ({@code MPI_ERR_BUFFER}) that does not touch the three that are waiting. In a third round, once the messages have been delivered, their space is used again. A buffered
 * send with no buffer attached is an error too, and so is one that fails after it has reserved its part of the buffer (the part is given back) and one whose type is not the one of the buffer. {@code Buffer_detach} waits for the messages that have not been delivered.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class BsendOutstanding
{
    private static final int LARGE = 1 << 18, SMALL = 100;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        // Without a buffer there is nothing to buffer the message in
        Members.rejects("a buffered send with no buffer attached", () -> MPI.COMM_WORLD.Bsend(new int[1], 0, 1, MPI.INT, 1 - MPI.COMM_WORLD.Rank(), 99));

        MPI.Buffer_attach(new BufferMPI(2 * LARGE + SMALL, MPI.INT));

        // The elements of the message are copied to the buffer, so the type of the buffer has to be the one of the message
        Members.rejects("a buffered send of doubles with a buffer of ints", () -> MPI.COMM_WORLD.Bsend(new double[1], 0, 1, MPI.DOUBLE, 1 - MPI.COMM_WORLD.Rank(), 97));

        // A send that fails after it has its part of the buffer gives it back: if it kept it, the three messages of the rounds would not fit
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT);

        gaps.Commit();

        for(int i = 0; i < 3; i++)
            Members.rejects("a buffered send of 400000 elements from an array that is too short for the type", () -> MPI.COMM_WORLD.Bsend(new int[4], 0, 100000, gaps, 1 - MPI.COMM_WORLD.Rank(), 98));

        round(0, false);
        round(1, true);
        round(2, false);
        detachWaits();

        Check.done();
        MPI.Finalize();
    }

    /** The buffer is detached when the messages in it have been delivered (MPI-1.1 3.6): rank 1 does not receive the large message for 600 ms, and the detach cannot return before. */
    private static void detachWaits() throws Exception
    {
        if(MPI.COMM_WORLD.Rank() == 0)
        {
            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, LARGE, 77), 0, LARGE, MPI.INT, 1, 70);

            long start = System.nanoTime();

            MPI.Buffer_detach();

            long millis = (System.nanoTime() - start) / 1_000_000;

            Check.that(millis >= 400, "Buffer_detach returned after " + millis + " ms with a large buffered message that the receiver had not received yet");
        }
        else
        {
            Thread.sleep(600);

            int[] got = new int[LARGE];

            MPI.COMM_WORLD.Recv(got, 0, LARGE, MPI.INT, 0, 70);
            Check.equal(Values.make(MPI.INT, LARGE, 77), got, "the message that was in the buffer when it was detached");
            MPI.Buffer_detach();
        }
    }

    private static void round(int round, boolean overflow) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        int tag = 10 * round, seed = 10 * round;

        if(rank == 0)
        {
            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, LARGE, seed + 1), 0, LARGE, MPI.INT, 1, tag + 1);

            Request second = MPI.COMM_WORLD.Ibsend(Values.make(MPI.INT, LARGE, seed + 2), 0, LARGE, MPI.INT, 1, tag + 2);

            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, SMALL, seed + 3), 0, SMALL, MPI.INT, 1, tag + 3);

            if(overflow)
            {
                // The small message is delivered at once by some devices (eager protocol) and its part is free again, so what does not fit for any device is one that is longer than it
                boolean failed = false;

                try
                {
                    MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, SMALL + 1, seed + 4), 0, SMALL + 1, MPI.INT, 1, tag + 4);
                }
                catch(MPIException e)
                {
                    failed = true;
                }

                Check.that(failed, "round " + round + ": a buffered send that does not fit in what is left of the attached buffer did not fail");
            }

            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 1, tag + 5);
            MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, tag + 6);
            second.Wait();
        }
        else
        {
            MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 0, tag + 5);
            Thread.sleep(500);

            int[] third = new int[SMALL], second = new int[LARGE], first = new int[LARGE];

            MPI.COMM_WORLD.Recv(third, 0, SMALL, MPI.INT, 0, tag + 3);
            MPI.COMM_WORLD.Recv(second, 0, LARGE, MPI.INT, 0, tag + 2);
            MPI.COMM_WORLD.Recv(first, 0, LARGE, MPI.INT, 0, tag + 1);
            Check.equal(Values.make(MPI.INT, SMALL, seed + 3), third, "round " + round + ": the third buffered message");
            Check.equal(Values.make(MPI.INT, LARGE, seed + 2), second, "round " + round + ": the second buffered message");
            Check.equal(Values.make(MPI.INT, LARGE, seed + 1), first, "round " + round + ": the first buffered message");
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 0, tag + 6);
        }
    }
}
