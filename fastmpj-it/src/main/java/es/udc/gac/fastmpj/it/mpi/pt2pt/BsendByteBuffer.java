package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.BufferMPI;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Prequest;
import mpi.Request;

/**
 * The buffer of the buffered sends as mpiJava 1.2 defines it (3.6): {@code MPI.Buffer_attach(byte[])} gives MPI a byte array for the messages of any type, whose space is counted in bytes
 * (what {@code Pack_size} returns for each message), and {@code MPI.Buffer_detach()} waits for the messages that are in it and returns the array that was attached. Rank 0 sends one
 * message of each basic type, {@code OBJECT} included, through a single buffer; then several large messages that are outstanding at the same time, with one that does not fit (an error
 * that touches none of the others) and the space used again once they are delivered. A message needs exactly {@code Pack_size} bytes, for a derived type and for objects too: a buffer one byte smaller refuses
 * it. Persistent {@code Bsend_init} requests use the buffer, a second attach is refused, and with the buffer detached a buffered send is an error.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class BsendByteBuffer
{
    private static final int N = 50, LARGE = 1 << 18, SMALL = 100;

    private static int rank, peer;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        rank = MPI.COMM_WORLD.Rank();
        peer = 1 - rank;

        everyType();
        outstanding();
        exactSizes();
        persistent();
        attachAndDetach();

        Check.done();
        MPI.Finalize();
    }

    /** The size of the message that {@code Values.make(type, count, seed)} makes: the one of the objects depends on their values. */
    private static int packSize(Datatype type, int count, int seed) throws MPIException
    {
        return type == MPI.OBJECT ? MPI.COMM_WORLD.Pack_size(count, (Object[]) Values.make(type, count, seed)) : MPI.COMM_WORLD.Pack_size(count, type);
    }

    /** The detach returns the array that was attached, and it is the same for the two ranks: the buffer is only of the sender. */
    private static void detach(byte[] attached, String what) throws MPIException
    {
        Check.that(MPI.Buffer_detach() == attached, "Buffer_detach did not return the array that was attached: " + what);
    }

    /** One buffer for the messages of every type: each takes the space that its packed size says. */
    private static void everyType() throws Exception
    {
        int total = 0;

        for(int i = 0; i < Values.TYPES.length; i++)
            total += packSize(Values.TYPES[i], N, i);

        if(rank == 0)
        {
            byte[] bytes = new byte[total];

            MPI.Buffer_attach(bytes);

            for(int i = 0; i < Values.TYPES.length; i++)
                MPI.COMM_WORLD.Bsend(Values.make(Values.TYPES[i], N, i), 0, N, Values.TYPES[i], 1, i);

            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 1, 100);
            detach(bytes, "a buffer for every type");
        }
        else
        {
            MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 0, 100);

            for(int i = Values.TYPES.length - 1; i >= 0; i--)
            {
                Object got = Values.blank(Values.TYPES[i], N);

                MPI.COMM_WORLD.Recv(got, 0, N, Values.TYPES[i], 0, i);
                Values.equal(Values.TYPES[i], Values.make(Values.TYPES[i], N, i), 0, got, 0, N, "message of " + Values.name(Values.TYPES[i]) + " from a byte buffer");
            }
        }
    }

    /** Two large messages and a small one wait in the buffer while rank 1 does not receive; a longer message than what is left is refused, and the space of the delivered ones is used again. */
    private static void outstanding() throws Exception
    {
        byte[] bytes = new byte[4 * (2 * LARGE + SMALL)];

        if(rank == 0)
            MPI.Buffer_attach(bytes);

        for(int round = 0; round < 2; round++)
        {
            int tag = 10 * (round + 1), seed = 10 * (round + 1);

            if(rank == 0)
            {
                MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, LARGE, seed + 1), 0, LARGE, MPI.INT, 1, tag + 1);

                Request second = MPI.COMM_WORLD.Ibsend(Values.make(MPI.INT, LARGE, seed + 2), 0, LARGE, MPI.INT, 1, tag + 2);

                MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, SMALL, seed + 3), 0, SMALL, MPI.INT, 1, tag + 3);

                // What does not fit for any device is a message longer than the small one, which may have been delivered already
                if(round == 1)
                    Members.rejects("a message that does not fit in what is left of the byte buffer", () -> MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, SMALL + 1, seed + 4), 0, SMALL + 1, MPI.INT, 1, tag + 4));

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
                Check.equal(Values.make(MPI.INT, SMALL, seed + 3), third, "round " + round + ": the third message of the byte buffer");
                Check.equal(Values.make(MPI.INT, LARGE, seed + 2), second, "round " + round + ": the second message of the byte buffer");
                Check.equal(Values.make(MPI.INT, LARGE, seed + 1), first, "round " + round + ": the first message of the byte buffer");
                MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 0, tag + 6);
            }
        }

        // The detach waits for the messages that are in the buffer: rank 1 does not receive the large one for 600 ms
        if(rank == 0)
        {
            MPI.COMM_WORLD.Bsend(Values.make(MPI.INT, LARGE, 77), 0, LARGE, MPI.INT, 1, 70);

            long start = System.nanoTime();

            detach(bytes, "outstanding messages");

            long millis = (System.nanoTime() - start) / 1_000_000;

            Check.that(millis >= 400, "Buffer_detach returned after " + millis + " ms with a large message in the byte buffer that the receiver had not received yet");
        }
        else
        {
            Thread.sleep(600);

            int[] got = new int[LARGE];

            MPI.COMM_WORLD.Recv(got, 0, LARGE, MPI.INT, 0, 70);
            Check.equal(Values.make(MPI.INT, LARGE, 77), got, "the message that was in the byte buffer when it was detached");
        }
    }

    /** A message needs as many bytes as {@code Pack_size} says, for a derived type (only the elements of the blocks) and for objects (their serialization). */
    private static void exactSizes() throws Exception
    {
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT);

        gaps.Commit();

        int items = 3, derived = packSize(gaps, items, 0), objects = packSize(MPI.OBJECT, 5, 8);

        Check.equal(3 * 4 * 4, derived, "Pack_size of 3 items of the vector type");

        int[] source = (int[]) Values.make(MPI.INT, 15, 7);

        if(rank == 0)
        {
            byte[] small = new byte[derived - 1], exact = new byte[derived];

            MPI.Buffer_attach(small);
            Members.rejects("3 items of a vector type in a buffer one byte smaller than their packed size", () -> MPI.COMM_WORLD.Bsend(source, 0, items, gaps, 1, 40));
            detach(small, "the buffer that was too small for the derived type");

            MPI.Buffer_attach(exact);
            MPI.COMM_WORLD.Bsend(source, 0, items, gaps, 1, 41);
            detach(exact, "the buffer of the exact size for the derived type");

            byte[] tooSmall = new byte[objects - 1];

            exact = new byte[objects];

            Object[] values = (Object[]) Values.make(MPI.OBJECT, 5, 8);

            MPI.Buffer_attach(tooSmall);
            Members.rejects("5 objects in a buffer one byte smaller than their serialization", () -> MPI.COMM_WORLD.Bsend(values, 0, 5, MPI.OBJECT, 1, 42));
            detach(tooSmall, "the buffer that was too small for the objects");

            MPI.Buffer_attach(exact);
            MPI.COMM_WORLD.Bsend(values, 0, 5, MPI.OBJECT, 1, 43);
            detach(exact, "the buffer of the exact size for the objects");
        }
        else
        {
            int[] got = new int[12], expected = new int[12];

            MPI.COMM_WORLD.Recv(got, 0, 12, MPI.INT, 0, 41);

            // Item k has the elements 5k, 5k+1, 5k+3 and 5k+4 of the array (the extent of the vector type is 5)
            for(int k = 0, n = 0; k < items; k++)
                for(int j : new int[] {0, 1, 3, 4})
                    expected[n++] = source[5 * k + j];

            Check.equal(expected, got, "3 items of a vector type sent from a buffer of the exact size");

            Object[] objectsGot = (Object[]) Values.blank(MPI.OBJECT, 5);

            MPI.COMM_WORLD.Recv(objectsGot, 0, 5, MPI.OBJECT, 0, 43);
            Values.equal(MPI.OBJECT, Values.make(MPI.OBJECT, 5, 8), 0, objectsGot, 0, 5, "5 objects sent from a buffer of the exact size");
        }
    }

    /** The persistent request keeps its send mode: each start takes its space from the byte buffer. */
    private static void persistent() throws Exception
    {
        byte[] bytes = new byte[2 * 4 * N];

        if(rank == 0)
        {
            int[] data = (int[]) Values.make(MPI.INT, N, 3);

            MPI.Buffer_attach(bytes);

            Prequest request = MPI.COMM_WORLD.Bsend_init(data, 0, N, MPI.INT, 1, 50);

            for(int i = 0; i < 2; i++)
            {
                request.Start();
                request.Wait();
            }

            request.Free();
            detach(bytes, "persistent requests");
        }
        else
        {
            for(int i = 0; i < 2; i++)
            {
                int[] got = new int[N];

                MPI.COMM_WORLD.Recv(got, 0, N, MPI.INT, 0, 50);
                Check.equal(Values.make(MPI.INT, N, 3), got, "message " + i + " of the persistent buffered send");
            }
        }
    }

    /** Only one buffer is attached at a time (MPI-1.3 3.6), whatever its kind, and with none attached a buffered send has nowhere to go. */
    private static void attachAndDetach() throws Exception
    {
        Check.that(MPI.Buffer_detach() == null, "Buffer_detach with no buffer attached did not return null");

        if(rank == 0)
        {
            byte[] first = new byte[100];

            MPI.Buffer_attach(first);
            Members.rejects("a second byte buffer", () -> MPI.Buffer_attach(new byte[10]));
            Members.rejects("a buffer of FastMPJ after a byte buffer", () -> MPI.Buffer_attach(new BufferMPI(10, MPI.INT)));
            detach(first, "the buffer of the second attach");

            MPI.Buffer_attach(new BufferMPI(10, MPI.INT));
            Check.that(MPI.Buffer_detach() == null, "Buffer_detach of a BufferMPI did not return null");

            Members.rejects("a buffered send with the buffer detached", () -> MPI.COMM_WORLD.Bsend(new int[1], 0, 1, MPI.INT, 1, 60));
        }
    }
}
