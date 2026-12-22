package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Request;

/**
 * A message longer than the receive buffer (MPI-1.1 3.2.4): it is an error ({@code MPI_ERR_TRUNCATE}), which in Java is an
 * {@code MPIException}, reported to the process that receives, in {@code Recv} or when the {@code Irecv} is completed
 * with {@code Wait} or {@code Test}; it is not silently cut and the program does not hang. The message is consumed, so
 * what is sent afterwards arrives right. It is checked with the message that was already there when the receive started
 * and with the receive that was posted first, with a short message and one large enough for the rendezvous protocol,
 * with objects, and with a process that sends to itself. The receive that was posted first is completed with
 * {@code Wait}, {@code Test} or {@code Get_status}. Every even rank sends to the next one, which receives with
 * room for 5 elements.
 */
// Not on mpidev: Open MPI 5.0.7 does not report the truncation of a message that a process sends to itself when the receive was posted first, and
// it writes past the end of the buffer when a longer message comes with the rendezvous protocol, so the run corrupts memory and either ends at once or hangs until
// its timeout (90 s, at random). Run it again on mpidev when they are fixed.
@MpiProgram(np = {2, 4}, timeoutSeconds = 90, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV, MpiProgram.Device.IBVDEV})
public class TruncatedReceive
{
    private static final int ROOM = 5, SHORT = 10, LARGE = 1 << 18;

    /** What the receiver does with the error: it has to be an MPIException that says that the message was truncated. */
    private static void expectTruncation(String scenario, MPIException error)
    {
        Check.that(error != null, scenario + ": a receive with room for " + ROOM + " elements of a longer message did not fail");
        Check.that(error.getMessage() != null && error.getMessage().toLowerCase().contains("truncated"), scenario + ": the message of the exception does not say that the message was truncated: " + error.getMessage());
    }

    /** How the receiver finds out that the receive posted first has completed. */
    private static final int WAIT = 0, TEST = 1, GET_STATUS = 2;

    private static void scenario(int k, String name, Datatype type, int n, boolean receiveFirst, int how, int peer, boolean sender) throws Exception
    {
        if(sender)
        {
            Object message = Values.make(type, n, k);

            if(receiveFirst)
            {
                MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, peer, 100 + k);
                MPI.COMM_WORLD.Send(message, 0, n, type, peer, k);
            }
            else
            {
                Request sent = MPI.COMM_WORLD.Isend(message, 0, n, type, peer, k);

                MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 100 + k);
                sent.Wait();
            }

            MPI.COMM_WORLD.Send(Values.make(MPI.INT, 3, k), 0, 3, MPI.INT, peer, 200 + k);
        }
        else
        {
            Object target = Values.blank(type, ROOM);
            MPIException error = null;

            if(receiveFirst)
            {
                Request receive = MPI.COMM_WORLD.Irecv(target, 0, ROOM, type, peer, k);

                MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, peer, 100 + k);

                try
                {
                    if(how == TEST)
                        while(receive.Test() == null)
                            Thread.yield();
                    else if(how == GET_STATUS)
                        while(receive.Get_status() == null)
                            Thread.yield();
                    else
                        receive.Wait();
                }
                catch(MPIException e)
                {
                    error = e;
                }
            }
            else
            {
                MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, peer, 100 + k);

                try
                {
                    MPI.COMM_WORLD.Recv(target, 0, ROOM, type, peer, k);
                }
                catch(MPIException e)
                {
                    error = e;
                }
            }

            expectTruncation(name, error);

            // The message was consumed: the next one arrives right
            int[] next = new int[3];

            MPI.COMM_WORLD.Recv(next, 0, 3, MPI.INT, peer, 200 + k);
            Check.equal(Values.make(MPI.INT, 3, k), next, name + ": the message after the truncated one");
        }
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;
        boolean sender = rank % 2 == 0;

        scenario(0, "short message, receive posted first, Wait", MPI.INT, SHORT, true, WAIT, peer, sender);
        scenario(1, "short message that was already there", MPI.INT, SHORT, false, WAIT, peer, sender);
        scenario(2, "short message, receive posted first, Test", MPI.INT, SHORT, true, TEST, peer, sender);
        scenario(3, "large message, receive posted first", MPI.INT, LARGE, true, WAIT, peer, sender);
        scenario(4, "large message that was already there", MPI.INT, LARGE, false, WAIT, peer, sender);
        scenario(5, "objects, receive posted first", MPI.OBJECT, SHORT, true, WAIT, peer, sender);
        scenario(6, "objects that were already there", MPI.OBJECT, SHORT, false, WAIT, peer, sender);
        scenario(7, "short message, receive posted first, Get_status", MPI.INT, SHORT, true, GET_STATUS, peer, sender);

        // A message to itself, with the message already there and with the receive posted first, for ints and for objects
        for(Datatype type : new Datatype[] {MPI.INT, MPI.OBJECT})
            for(boolean receiveFirst : new boolean[] {false, true})
            {
                String name = "message to itself, " + Values.name(type) + (receiveFirst ? ", receive posted first" : ", message already there");
                Object target = Values.blank(type, ROOM);
                MPIException error = null;
                Request toItself = null, receive = null;

                if(receiveFirst)
                    receive = MPI.COMM_WORLD.Irecv(target, 0, ROOM, type, rank, 7);
                else
                    toItself = MPI.COMM_WORLD.Isend(Values.make(type, SHORT, 7), 0, SHORT, type, rank, 7);

                try
                {
                    if(receiveFirst)
                    {
                        MPI.COMM_WORLD.Isend(Values.make(type, SHORT, 7), 0, SHORT, type, rank, 7).Wait();
                        receive.Wait();
                    }
                    else
                        MPI.COMM_WORLD.Recv(target, 0, ROOM, type, rank, 7);
                }
                catch(MPIException e)
                {
                    error = e;
                }

                if(toItself != null)
                    toItself.Wait();

                expectTruncation(name, error);
            }

        Check.done();
        MPI.Finalize();
    }
}
