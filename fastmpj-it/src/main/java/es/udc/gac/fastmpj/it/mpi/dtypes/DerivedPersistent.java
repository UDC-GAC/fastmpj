package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.BufferMPI;
import mpi.Datatype;
import mpi.MPI;
import mpi.Prequest;
import mpi.Request;
import mpi.Status;

/**
 * Persistent requests (MPI-1.3 3.9) of the derived types that are not contiguous: a request created once with {@code Send_init}, {@code Ssend_init}, {@code Rsend_init}, {@code Bsend_init} or
 * {@code Recv_init} takes the elements that the items of the type pick from the array each time that it is started, and a receive puts the elements of each message where the items go and
 * leaves the rest of the array as it was, every time that it is started again, whichever way the program finds that it is complete: {@code Wait}, {@code Test}, {@code Waitall},
 * {@code Waitany}, {@code Waitsome}, {@code Testall}, {@code Testany}, {@code Testsome} or {@code Get_status} followed by {@code Wait} (the elements are put once: the program takes the array
 * for itself in between). {@code Startall} starts several. Starting a request with an array that is too short for the type is an error, and an empty request and one with
 * {@code MPI.PROC_NULL} complete with nothing received.
 */
@MpiProgram(np = {2}, timeoutSeconds = 120)
public class DerivedPersistent
{
    private static final int SEND_INIT = 0, SSEND_INIT = 1, RSEND_INIT = 2, BSEND_INIT = 3;
    private static final String[] SENDS = {"Send_init", "Ssend_init", "Rsend_init", "Bsend_init"};

    private static final int WAIT = 0, TEST = 1, WAITALL = 2, WAITANY = 3, WAITSOME = 4, TESTALL = 5, TESTANY = 6, TESTSOME = 7, GET_STATUS_WAIT = 8, GET_STATUS_TEST = 9;
    private static final String[] RECVS = {"Wait", "Test", "Waitall", "Waitany", "Waitsome", "Testall", "Testany", "Testsome", "Get_status and Wait", "Get_status and Test"};

    private static final int ROUNDS = 3, COUNT = 2, OFFSET = 1, ROOM = 12, READY = 10000, ACK = 20000;

    /** Pairs of elements with a gap: the displacements 0, 1, 3 and 4 of each item, 5 apart. */
    private static final int[] DISPS = {0, 1, 3, 4};
    private static final int EXTENT = 5, SIZE = 4;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int tag = 1;

        for(Datatype base : new Datatype[] {MPI.INT, MPI.OBJECT})
        {
            Datatype type = Datatype.Vector(2, 2, 3, base);

            type.Commit();
            MPI.Buffer_attach(new BufferMPI(1000, base));

            for(int send = 0; send < SENDS.length; send++)
                for(int recv = 0; recv < RECVS.length; recv++)
                    exchange(type, base, send, recv, tag++);

            MPI.Buffer_detach();
            ring(type, base, tag++);
        }

        refusals();
        empty();

        Check.done();
        MPI.Finalize();
    }

    /** The positions of the array that a message of the items goes to. */
    private static int position(int element)
    {
        return OFFSET + (element / SIZE) * EXTENT + DISPS[element % SIZE];
    }

    /**
     * Rank 0 starts a persistent send {@code ROUNDS} times with another content of the array each time, rank 1 starts a persistent receive {@code ROUNDS} times and finds each message at the
     * positions that the type picks.
     */
    private static void exchange(Datatype type, Datatype base, int send, int recv, int tag) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        String text = Values.name(base) + " sent with " + SENDS[send] + " and received with " + RECVS[recv];
        boolean ready = send == RSEND_INIT, buffered = send == BSEND_INIT;

        if(rank == 0)
        {
            Object array = Values.make(base, ROOM, 0);
            Prequest request = send == SEND_INIT ? MPI.COMM_WORLD.Send_init(array, OFFSET, COUNT, type, 1, tag) : send == SSEND_INIT ? MPI.COMM_WORLD.Ssend_init(array, OFFSET, COUNT, type, 1, tag)
                    : send == RSEND_INIT ? MPI.COMM_WORLD.Rsend_init(array, OFFSET, COUNT, type, 1, tag) : MPI.COMM_WORLD.Bsend_init(array, OFFSET, COUNT, type, 1, tag);

            for(int round = 0; round < ROUNDS; round++)
            {
                // What is sent is what the array has when the request is started
                System.arraycopy(Values.make(base, ROOM, 10 * tag + round), 0, array, 0, ROOM);

                if(ready)
                    MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, tag + READY);

                request.Start();
                request.Wait();

                if(buffered)
                    MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, tag + ACK);
            }
        }
        else
        {
            Object into = Values.make(base, ROOM, 77);
            Prequest request = MPI.COMM_WORLD.Recv_init(into, OFFSET, COUNT, type, 0, tag);

            for(int round = 0; round < ROUNDS; round++)
            {
                Object sent = Values.make(base, ROOM, 10 * tag + round);
                Object expected = Values.make(base, ROOM, 77);
                String what = text + ", round " + round;

                // The elements that the last round put are still there when the next one starts, unless the program changes them
                System.arraycopy(Values.make(base, ROOM, 77), 0, into, 0, ROOM);
                request.Start();

                if(ready)
                    MPI.COMM_WORLD.Send(new int[1], 0, 1, MPI.INT, 0, tag + READY);

                for(int e = 0; e < COUNT * SIZE; e++)
                    Array.set(expected, position(e), Array.get(sent, position(e)));

                Status status = complete(request, recv, base, expected, into, what);

                Values.equal(base, expected, 0, into, 0, ROOM, what + ": the array after the receive");
                Check.equal(COUNT * SIZE, status.Get_elements(type), what + ": Get_elements");
                Check.equal(COUNT, status.Get_count(type), what + ": Get_count");
                Check.equal(0, status.source, what + ": source");
                Check.equal(tag, status.tag, what + ": tag");

                if(buffered)
                    MPI.COMM_WORLD.Send(new int[1], 0, 1, MPI.INT, 0, tag + ACK);
            }
        }
    }

    /**
     * Completes the request the way that {@code how} says and returns its status. After {@code Get_status} says that it is complete the elements are in the array: the program checks them,
     * changes the array (as the owner of it may) and completes the request, which must not put them again.
     */
    private static Status complete(Prequest request, int how, Datatype base, Object expected, Object into, String what) throws Exception
    {
        long deadline = System.nanoTime() + 30_000_000_000L;
        Request[] one = {request};

        switch(how)
        {
            case WAIT:
                return request.Wait();
            case WAITALL:
                return Request.Waitall(one)[0];
            case WAITANY:
                return Request.Waitany(one);
            case WAITSOME:
            {
                Status[] done = Request.Waitsome(one);

                Check.equal(1, done.length, what + ": the statuses that Waitsome returned for one request");

                return done[0];
            }
            default:
                if(how == GET_STATUS_WAIT || how == GET_STATUS_TEST)
                {
                    Status early;

                    while((early = request.Get_status()) == null)
                        patience(deadline);

                    Values.equal(base, expected, 0, into, 0, ROOM, what + ": the array after Get_status says that the receive is complete");

                    Object other = Values.make(base, ROOM, 99);

                    System.arraycopy(other, 0, into, 0, ROOM);
                    System.arraycopy(other, 0, expected, 0, ROOM);

                    if(how == GET_STATUS_WAIT)
                        return request.Wait();
                }

                while(true)
                {
                    Status status;

                    if(how == TESTANY)
                        status = Request.Testany(one);
                    else if(how == TESTALL)
                    {
                        Status[] statuses = Request.Testall(one);

                        status = statuses == null ? null : statuses[0];
                    }
                    else if(how == TESTSOME)
                    {
                        Status[] statuses = Request.Testsome(one);

                        status = statuses.length == 0 ? null : statuses[0];
                    }
                    else
                        status = request.Test();

                    if(status != null)
                        return status;

                    patience(deadline);
                }
        }
    }

    private static void patience(long deadline)
    {
        if(System.nanoTime() > deadline)
            Check.fail("a request that was tested for 30 s did not complete");

        Thread.yield();
    }

    /**
     * Every rank sends 2 items of the type to the one on its right and receives from the one on its left with requests that are started together by {@code Startall} and completed by
     * {@code Waitall}, with the array of the send changed between rounds.
     */
    private static void ring(Datatype type, Datatype base, int tag) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank(), size = MPI.COMM_WORLD.Size();
        int right = (rank + 1) % size, left = (rank + size - 1) % size;
        Object out = Values.make(base, ROOM, 0), in = Values.make(base, ROOM, 77);
        Prequest[] both = {MPI.COMM_WORLD.Send_init(out, OFFSET, COUNT, type, right, tag), MPI.COMM_WORLD.Recv_init(in, OFFSET, COUNT, type, left, tag)};

        for(int round = 0; round < ROUNDS; round++)
        {
            Object theirs = Values.make(base, ROOM, 1000 * left + round), expected = Values.make(base, ROOM, 77);

            System.arraycopy(Values.make(base, ROOM, 1000 * rank + round), 0, out, 0, ROOM);
            System.arraycopy(expected, 0, in, 0, ROOM);

            for(int e = 0; e < COUNT * SIZE; e++)
                Array.set(expected, position(e), Array.get(theirs, position(e)));

            Prequest.Startall(both);
            Request.Waitall(both);
            Values.equal(base, expected, 0, in, 0, ROOM, "the ring with Startall and Waitall of " + Values.name(base) + ", round " + round);
        }
    }

    /** An array that is too short for the items, or an offset that puts the first displacement before the start, is an error of the call that starts the request. */
    private static void refusals() throws Exception
    {
        Datatype type = Datatype.Vector(2, 2, 3, MPI.INT), before = Datatype.Indexed(new int[] {1}, new int[] {-2}, MPI.INT);
        int peer = 1 - MPI.COMM_WORLD.Rank();

        type.Commit();
        before.Commit();

        Members.rejects("Send_init of 2 items of a vector from an array of 10 at offset 1", () -> MPI.COMM_WORLD.Send_init(new int[10], 1, COUNT, type, peer, 2600).Start());
        Members.rejects("Recv_init of 2 items of a vector into an array of 10 at offset 1", () -> MPI.COMM_WORLD.Recv_init(new int[10], 1, COUNT, type, peer, 2601).Start());
        Members.rejects("Send_init of a type that starts 2 before the offset 1", () -> MPI.COMM_WORLD.Send_init(new int[10], 1, 1, before, peer, 2602).Start());
    }

    /** An empty message and the null process: the request completes with nothing received and the array as it was. */
    private static void empty() throws Exception
    {
        Datatype type = Datatype.Vector(2, 2, 3, MPI.INT);
        int[] into = (int[]) Values.make(MPI.INT, ROOM, 3);

        type.Commit();

        Prequest none = MPI.COMM_WORLD.Recv_init(into, OFFSET, COUNT, type, MPI.PROC_NULL, 2700);

        for(int round = 0; round < ROUNDS; round++)
        {
            none.Start();

            Status status = none.Wait();

            Check.equal((int[]) Values.make(MPI.INT, ROOM, 3), into, "the array after a persistent receive from the null process, round " + round);
            Check.equal(0, status.Get_elements(type), "the elements of a persistent receive from the null process, round " + round);
        }

        int peer = 1 - MPI.COMM_WORLD.Rank();

        if(MPI.COMM_WORLD.Rank() == 0)
        {
            Prequest send = MPI.COMM_WORLD.Send_init(into, OFFSET, 0, type, peer, 2701);

            send.Start();
            send.Wait();
        }
        else
        {
            int[] other = (int[]) Values.make(MPI.INT, ROOM, 4);
            Prequest receive = MPI.COMM_WORLD.Recv_init(other, OFFSET, COUNT, type, peer, 2701);

            receive.Start();

            Status status = receive.Wait();

            Check.equal((int[]) Values.make(MPI.INT, ROOM, 4), other, "the array after an empty message received with a persistent request");
            Check.equal(0, status.Get_elements(type), "the elements of an empty message received with a persistent request");
        }
    }
}
