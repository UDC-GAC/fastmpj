package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.BufferMPI;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Request;
import mpi.Status;

/**
 * Messages of the derived types that are not contiguous (MPI-1.3 3.12 and 3.2.5, mpiJava 1.2 3.12): a send of {@code count} items takes the elements that the displacement
 * sequence picks, one extent apart for each item, and a receive puts the elements of the message where the sequence says and leaves the rest of the array as it was. It is
 * checked with a vector, an hvector, an indexed with its blocks out of order, an hindexed, a vector of vectors, an indexed of pairs and a contiguous type of vectors (which is
 * not contiguous) and a vector of the contiguous type of a contiguous type, with every send mode ({@code Send}, {@code Ssend}, {@code Rsend}, {@code Bsend} and their {@code I} forms) against every way of finding out that a receive is complete
 * ({@code Recv}; and {@code Irecv} with {@code Wait}, {@code Test}, {@code Waitall}, {@code Waitany}, {@code Waitsome}, {@code Testall}, {@code Testany}, {@code Testsome} or
 * {@code Get_status}, which is followed by {@code Wait} or {@code Test}, and the elements are put once). Messages that have the signature of the type but not its layout match each
 * other; a message that is not a whole number of items is received into the first displacements of the last item, {@code Get_elements} says how many elements it has and
 * {@code Get_count} says {@code MPI_UNDEFINED} (example 3.29); {@code Probe} counts in items and in elements; a message that is longer than the receive is a truncation error and the next
 * message arrives right; an array that is too short for the type is an error; an empty message and {@code MPI.PROC_NULL} leave the array as it was; {@code Sendrecv} works with the types.
 */
@MpiProgram(np = {2}, timeoutSeconds = 180)
public class DerivedComm
{
    private static final int SEND = 0, SSEND = 1, ISEND = 2, ISSEND = 3, RSEND = 4, IRSEND = 5, BSEND = 6, IBSEND = 7;
    private static final String[] SENDS = {"Send", "Ssend", "Isend", "Issend", "Rsend", "Irsend", "Bsend", "Ibsend"};

    private static final int RECV = 0, WAIT = 1, TEST = 2, WAITALL = 3, WAITANY = 4, WAITSOME = 5, TESTALL = 6, TESTANY = 7, TESTSOME = 8, GET_STATUS_WAIT = 9, GET_STATUS_TEST = 10;
    private static final String[] RECVS = {"Recv", "Irecv and Wait", "Irecv and Test", "Irecv and Waitall", "Irecv and Waitany", "Irecv and Waitsome", "Irecv and Testall", "Irecv and Testany", "Irecv and Testsome",
            "Irecv, Get_status and Wait", "Irecv, Get_status and Test"};

    /** The handshakes: tags of the messages of the test are below 2000 and these are above them, all below the 32767 that MPI guarantees. */
    private static final int READY = 10000, ACK = 20000;

    private static final class Shape
    {
        final String name;
        final Datatype type;
        final Model model;

        Shape(String name, Datatype type, Model model) throws MPIException
        {
            this.name = name;
            this.type = type;
            this.model = model;
            type.Commit();
        }
    }

    private static List<Shape> shapes(Datatype base) throws MPIException
    {
        Model one = Model.basic();
        int[] indexedLengths = {2, 1, 3}, indexedDisps = {6, 0, 3}, hindexedLengths = {1, 2}, hindexedDisps = {7, 2}, pairLengths = {1, 2}, pairDisps = {3, 0};
        Datatype inner = Datatype.Vector(2, 1, 2, base);
        Datatype pair = Datatype.Contiguous(2, base);
        Datatype spaced = Datatype.Vector(2, 1, 3, base);
        Datatype quad = Datatype.Contiguous(2, pair);
        List<Shape> shapes = new ArrayList<>();

        inner.Commit();
        pair.Commit();
        spaced.Commit();
        quad.Commit();
        shapes.add(new Shape("a vector", Datatype.Vector(3, 2, 4, base), Model.vector(3, 2, 4, one)));
        shapes.add(new Shape("an hvector", Datatype.Hvector(2, 3, 5, base), Model.hvector(2, 3, 5, one)));
        shapes.add(new Shape("an indexed", Datatype.Indexed(indexedLengths, indexedDisps, base), Model.indexed(indexedLengths, indexedDisps, one)));
        shapes.add(new Shape("an hindexed", Datatype.Hindexed(hindexedLengths, hindexedDisps, base), Model.hindexed(hindexedLengths, hindexedDisps, one)));
        shapes.add(new Shape("a vector of vectors", Datatype.Vector(2, 1, 3, inner), Model.vector(2, 1, 3, Model.vector(2, 1, 2, one))));
        shapes.add(new Shape("an indexed of pairs", Datatype.Indexed(pairLengths, pairDisps, pair), Model.indexed(pairLengths, pairDisps, Model.contiguous(2, one))));
        // Its items are one extent apart, and the extent of a vector is not its size: it is not a block of elements
        shapes.add(new Shape("a contiguous type of vectors", Datatype.Contiguous(2, spaced), Model.contiguous(2, Model.vector(2, 1, 3, one))));
        // The elements of a type that is a contiguous type of a contiguous type of the basic one are the basic ones, whatever the depth
        shapes.add(new Shape("a vector of quadruples", Datatype.Vector(2, 1, 2, quad), Model.vector(2, 1, 2, Model.contiguous(2, Model.contiguous(2, one)))));
        // The markers change the extent: 2 elements in an extent of 5 that starts 1 before them
        shapes.add(new Shape("a struct with markers", Datatype.Struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Datatype[] {MPI.LB, base, MPI.UB}),
                Model.struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Model[] {Model.lbMarker(), one, Model.ubMarker()})));
        shapes.add(new Shape("a struct of a vector and elements", Datatype.Struct(new int[] {1, 2}, new int[] {0, 9}, new Datatype[] {inner, base}),
                Model.struct(new int[] {1, 2}, new int[] {0, 9}, new Model[] {Model.vector(2, 1, 2, one), one})));

        return shapes;
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int tag = 1;

        for(Datatype base : new Datatype[] {MPI.INT, MPI.OBJECT})
        {
            MPI.Buffer_attach(new BufferMPI(1000, base));

            for(Shape shape : shapes(base))
                for(int send = 0; send < SENDS.length; send++)
                    for(int recv = 0; recv < RECVS.length; recv++)
                    {
                        // A ready send needs the receive to be posted
                        if((send == RSEND || send == IRSEND) && recv == RECV)
                            continue;

                        exchange(shape, base, 2, send, recv, tag++);
                    }

            MPI.Buffer_detach();
            partial(base);

            // Probe with objects is DerivedProbeObjects: mpidev cannot count the objects of a message that is probed
            if(base != MPI.OBJECT)
                probe(base);

            truncation(base);
        }

        matching();
        empty();
        sendrecv();
        shortArrays();

        Check.done();
        MPI.Finalize();
    }

    /**
     * Rank 0 sends {@code count} items of the type from an array and rank 1 receives them into an array that is full of other values, at the same offset: the elements
     * of the message are at the positions that the type picks and nowhere else.
     */
    private static void exchange(Shape shape, Datatype base, int count, int send, int recv, int tag) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();

        if(rank > 1)
            return;

        Model model = shape.model;
        int offset = Math.max(0, -model.minDisp()) + 3;
        int span = offset + Math.max(0, count - 1) * Math.max(model.extent(), 0) + model.maxDisp() + 4;
        String text = shape.name + " of " + Values.name(base) + " sent with " + SENDS[send] + " and received with " + RECVS[recv];
        boolean ready = send == RSEND || send == IRSEND, buffered = send == BSEND || send == IBSEND;
        Object source = Values.make(base, span, 5);

        if(rank == 0)
        {
            if(ready)
                MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, tag + READY);

            switch(send)
            {
                case SEND:
                    MPI.COMM_WORLD.Send(source, offset, count, shape.type, 1, tag);
                    break;
                case SSEND:
                    MPI.COMM_WORLD.Ssend(source, offset, count, shape.type, 1, tag);
                    break;
                case RSEND:
                    MPI.COMM_WORLD.Rsend(source, offset, count, shape.type, 1, tag);
                    break;
                case BSEND:
                    MPI.COMM_WORLD.Bsend(source, offset, count, shape.type, 1, tag);
                    break;
                case ISEND:
                    MPI.COMM_WORLD.Isend(source, offset, count, shape.type, 1, tag).Wait();
                    break;
                case ISSEND:
                    MPI.COMM_WORLD.Issend(source, offset, count, shape.type, 1, tag).Wait();
                    break;
                case IRSEND:
                    MPI.COMM_WORLD.Irsend(source, offset, count, shape.type, 1, tag).Wait();
                    break;
                default:
                    MPI.COMM_WORLD.Ibsend(source, offset, count, shape.type, 1, tag).Wait();
            }

            // The attached buffer is the same for the next message: it is not used again until this one has been received
            if(buffered)
                MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, tag + ACK);

            return;
        }

        Object into = Values.make(base, span, 77);
        Object expected = Values.make(base, span, 77);

        for(int i = 0; i < count; i++)
            for(int j = 0; j < model.size(); j++)
            {
                int at = offset + i * model.extent() + model.disps[j];

                Array.set(expected, at, Array.get(source, at));
            }

        Consumer<Status> verify = status ->
        {
            try
            {
                Values.equal(base, expected, 0, into, 0, span, text + ": what the receive leaves in the array");
                Check.equal(count * model.size(), status.Get_elements(shape.type), text + ": Get_elements");
                Check.equal(count, status.Get_count(shape.type), text + ": Get_count");
                Check.equal(0, status.source, text + ": source");
                Check.equal(tag, status.tag, text + ": tag");
            }
            catch(MPIException e)
            {
                Check.fail(text + ": " + e);
            }
        };
        // After Get_status the elements are in place; the program takes the array for itself, and a Wait or a Test that put them again would take it back
        Runnable overwrite = () ->
        {
            Object other = Values.make(base, span, 99);

            System.arraycopy(other, 0, into, 0, span);
            System.arraycopy(other, 0, expected, 0, span);
        };
        Status status;

        if(recv == RECV)
            status = MPI.COMM_WORLD.Recv(into, offset, count, shape.type, 0, tag);
        else
        {
            Request request = MPI.COMM_WORLD.Irecv(into, offset, count, shape.type, 0, tag);

            if(ready)
                MPI.COMM_WORLD.Send(new int[1], 0, 1, MPI.INT, 0, tag + READY);

            status = complete(request, recv, verify, overwrite);
        }

        verify.accept(status);

        if(buffered)
            MPI.COMM_WORLD.Send(new int[1], 0, 1, MPI.INT, 0, tag + ACK);
    }

    /**
     * Completes the request the way that {@code how} says and returns its status. After {@code Get_status} says that it is complete, the elements are already in the array: they are
     * checked, {@code overwrite} changes the array and its expected contents, and the request is completed.
     */
    private static Status complete(Request request, int how, Consumer<Status> verify, Runnable overwrite) throws Exception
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

                Check.equal(1, done.length, "the statuses that Waitsome returned for one request");

                return done[0];
            }
            default:
                boolean peek = how == GET_STATUS_WAIT || how == GET_STATUS_TEST;

                if(peek)
                {
                    Status early;

                    while((early = request.Get_status()) == null)
                        patience(deadline);

                    verify.accept(early);
                    overwrite.run();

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

    /** The signature of a message is what has to match, not its layout (example 3.28 for types that are not contiguous). */
    private static void matching() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype vector = Datatype.Vector(3, 2, 3, MPI.INT), indexed = Datatype.Indexed(new int[] {2, 4}, new int[] {6, 0}, MPI.INT);
        int[] ten = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};

        vector.Commit();
        indexed.Commit();

        // The vector picks 0, 1, 3, 4, 6 and 7, and the indexed 6, 7 and then 0 to 3
        if(rank == 0)
        {
            MPI.COMM_WORLD.Send(ten, 0, 6, MPI.INT, 1, 2001);
            MPI.COMM_WORLD.Send(ten, 0, 6, MPI.INT, 1, 2002);
            MPI.COMM_WORLD.Send(ten, 0, 1, vector, 1, 2003);
            MPI.COMM_WORLD.Send(ten, 0, 1, vector, 1, 2004);
        }
        else if(rank == 1)
        {
            int[] b = new int[10];

            MPI.COMM_WORLD.Recv(b, 0, 1, vector, 0, 2001);
            Check.equal(new int[] {1, 2, 0, 3, 4, 0, 5, 6, 0, 0}, b, "6 ints received as a vector");

            b = new int[10];
            MPI.COMM_WORLD.Recv(b, 0, 1, indexed, 0, 2002);
            Check.equal(new int[] {3, 4, 5, 6, 0, 0, 1, 2, 0, 0}, b, "6 ints received as an indexed");

            b = new int[6];
            MPI.COMM_WORLD.Recv(b, 0, 6, MPI.INT, 0, 2003);
            Check.equal(new int[] {1, 2, 4, 5, 7, 8}, b, "a vector received as 6 ints");

            b = new int[10];
            MPI.COMM_WORLD.Recv(b, 0, 1, indexed, 0, 2004);
            Check.equal(new int[] {4, 5, 7, 8, 0, 0, 1, 2, 0, 0}, b, "a vector received as an indexed");
        }
    }

    /** The type of the next tests: pairs of elements with a gap, which pick 0, 1, 3 and 4 of each 5. */
    private static Datatype gaps(Datatype base) throws MPIException
    {
        Datatype type = Datatype.Vector(2, 2, 3, base);

        type.Commit();

        return type;
    }

    private static final int[] GAP_DISPS = {0, 1, 3, 4};
    private static final int GAP_EXTENT = 5, GAP_SIZE = 4, GAP_OFFSET = 1, GAP_ROOM = 12;

    /** Where the element {@code e} of a message goes when 2 items of {@link #gaps} are received at {@link #GAP_OFFSET}: the last item takes as many of its displacements as there are elements. */
    private static int gapPosition(int e)
    {
        return GAP_OFFSET + (e / GAP_SIZE) * GAP_EXTENT + GAP_DISPS[e % GAP_SIZE];
    }

    /** Example 3.29: the elements that do not fill the last item go to its first displacements; {@code Get_count} is {@code MPI_UNDEFINED} unless the items are whole. */
    private static void partial(Datatype base) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type = gaps(base);
        int[] sizes = {5, 3, 4, 8, 0, 6, 1, 7};
        Object message = Values.make(base, 8, 11);

        for(int k = 0; k < sizes.length; k++)
        {
            int n = sizes[k], tag = 2100 + k;

            if(rank == 0)
                MPI.COMM_WORLD.Send(message, 0, n, base, 1, tag);
            else if(rank == 1)
            {
                // What the message does not reach has to stay as it was, so the array is not blank
                Object into = Values.make(base, GAP_ROOM, 77), expected = Values.make(base, GAP_ROOM, 77);
                Status status = k % 2 == 0 ? MPI.COMM_WORLD.Recv(into, GAP_OFFSET, 2, type, 0, tag) : MPI.COMM_WORLD.Irecv(into, GAP_OFFSET, 2, type, 0, tag).Wait();
                String what = "a message of " + n + " " + Values.name(base) + " received as 2 items of a vector of pairs with a gap";

                for(int e = 0; e < n; e++)
                    Array.set(expected, gapPosition(e), Array.get(message, e));

                Values.equal(base, expected, 0, into, 0, GAP_ROOM, what + ": the array");
                Check.equal(n, status.Get_elements(type), what + ": Get_elements");
                Check.equal(n % GAP_SIZE == 0 ? n / GAP_SIZE : MPI.UNDEFINED, status.Get_count(type), what + ": Get_count");
                Check.equal(n, status.Get_count(base), what + ": Get_count as basic elements");
            }
        }
    }

    /** {@code Probe} counts items and elements of a message that a type sent. */
    private static void probe(Datatype base) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type = gaps(base);
        Object twelve = Values.make(base, 12, 13);

        if(rank == 0)
            MPI.COMM_WORLD.Isend(twelve, 0, 2, type, 1, 2200).Wait();
        else if(rank == 1)
        {
            Status probed = MPI.COMM_WORLD.Probe(0, 2200);
            String what = " of a probed message of 2 items of a vector of " + Values.name(base);

            Check.equal(2, probed.Get_count(type), "the count" + what);
            Check.equal(8, probed.Get_elements(type), "the elements" + what);
            Check.equal(8, probed.Get_count(base), "the count as basic elements" + what);

            Object got = Values.blank(base, 8), expected = Values.blank(base, 8);
            int[] picked = {0, 1, 3, 4, 5, 6, 8, 9};

            MPI.COMM_WORLD.Recv(got, 0, 8, base, 0, 2200);

            for(int e = 0; e < 8; e++)
                Array.set(expected, e, Array.get(twelve, picked[e]));

            Values.equal(base, expected, 0, got, 0, 8, "the message of 2 items of a vector received as basic elements");
        }
    }

    /** A message of 9 elements does not fit 2 items of 4: it is a truncation error and the next message arrives right. */
    private static void truncation(Datatype base) throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type = gaps(base);

        for(int k = 0; k < 2; k++)
        {
            int tag = 2300 + 2 * k;
            Object longer = Values.make(base, 9, 17), next = Values.make(base, 4, 19);

            if(rank == 0)
            {
                MPI.COMM_WORLD.Send(longer, 0, 9, base, 1, tag);
                MPI.COMM_WORLD.Send(next, 0, 4, base, 1, tag + 1);
            }
            else if(rank == 1)
            {
                MPIException error = null;
                String how = (k == 0 ? "Recv" : "Irecv and Wait") + " of " + Values.name(base);

                try
                {
                    if(k == 0)
                        MPI.COMM_WORLD.Recv(Values.blank(base, GAP_ROOM), GAP_OFFSET, 2, type, 0, tag);
                    else
                        MPI.COMM_WORLD.Irecv(Values.blank(base, GAP_ROOM), GAP_OFFSET, 2, type, 0, tag).Wait();
                }
                catch(MPIException e)
                {
                    error = e;
                }

                Check.that(error != null, "a message of 9 elements received with " + how + " into 2 items of 4 did not fail");
                Check.that(error != null && error.getMessage() != null && error.getMessage().toLowerCase().contains("truncated"),
                        "the exception of the truncation with " + how + " does not say that the message was truncated: " + (error == null ? null : error.getMessage()));

                Object got = Values.blank(base, 4);

                MPI.COMM_WORLD.Recv(got, 0, 4, base, 0, tag + 1);
                Values.equal(base, next, 0, got, 0, 4, "the message after a truncation with " + how);
            }
        }
    }

    /** An empty message, and the null process: nothing is sent, nothing is received and the array is as it was. */
    private static void empty() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();
        Datatype type = gaps(MPI.INT);

        if(rank == 0)
            MPI.COMM_WORLD.Send(new int[GAP_ROOM], GAP_OFFSET, 0, type, 1, 2400);
        else if(rank == 1)
        {
            int[] into = (int[]) Values.make(MPI.INT, GAP_ROOM, 3);
            Status status = MPI.COMM_WORLD.Recv(into, GAP_OFFSET, 2, type, 0, 2400);

            Check.equal((int[]) Values.make(MPI.INT, GAP_ROOM, 3), into, "the array after an empty message");
            Check.equal(0, status.Get_elements(type), "the elements of an empty message received as a vector");
            Check.equal(0, status.Get_count(type), "the count of an empty message received as a vector");
        }

        if(rank < 2)
        {
            int[] into = (int[]) Values.make(MPI.INT, GAP_ROOM, 4);

            MPI.COMM_WORLD.Isend(into, GAP_OFFSET, 1, type, MPI.PROC_NULL, 2401).Wait();
            MPI.COMM_WORLD.Recv(into, GAP_OFFSET, 1, type, MPI.PROC_NULL, 2402);
            Check.equal((int[]) Values.make(MPI.INT, GAP_ROOM, 4), into, "the array after a receive from the null process");
        }
    }

    /** {@code Sendrecv} (it is made of nonblocking operations): each rank sends 2 items to the other and receives 2 from it, with the type on one side and with basic elements on the other. */
    private static void sendrecv() throws Exception
    {
        int rank = MPI.COMM_WORLD.Rank();

        if(rank > 1)
            return;

        int peer = 1 - rank;
        Datatype type = gaps(MPI.INT);
        int[] mine = (int[]) Values.make(MPI.INT, GAP_ROOM, rank + 1), theirs = (int[]) Values.make(MPI.INT, GAP_ROOM, peer + 1);
        int[] into = new int[GAP_ROOM], expected = new int[GAP_ROOM];

        Status status = MPI.COMM_WORLD.Sendrecv(mine, GAP_OFFSET, 2, type, peer, 2500, into, GAP_OFFSET, 2, type, peer, 2500);

        for(int e = 0; e < 8; e++)
            expected[gapPosition(e)] = theirs[gapPosition(e)];

        Check.equal(expected, into, "what Sendrecv received with a vector on both sides");
        Check.equal(2, status.Get_count(type), "the count of Sendrecv with a vector on both sides");

        int[] flat = new int[8];

        MPI.COMM_WORLD.Sendrecv(mine, GAP_OFFSET, 2, type, peer, 2501, flat, 0, 8, MPI.INT, peer, 2501);

        for(int e = 0; e < 8; e++)
            Check.equal(theirs[gapPosition(e)], flat[e], "the element " + e + " that Sendrecv received as an int from a vector");
    }

    /** An array that is too short for the items, or an offset that puts the first displacement before the start, is an error of the call and nothing is sent. */
    private static void shortArrays() throws Exception
    {
        if(MPI.COMM_WORLD.Rank() != 0)
            return;

        Datatype type = gaps(MPI.INT);
        Datatype before = Datatype.Indexed(new int[] {1}, new int[] {-2}, MPI.INT);

        before.Commit();

        // One item picks 0, 1, 3 and 4 from the offset and two items go up to 9
        Members.rejects("a send of 1 item from an array of 4", () -> MPI.COMM_WORLD.Send(new int[4], 0, 1, type, 1, 2600));
        Members.rejects("a send of 2 items from an array of 10 at offset 1", () -> MPI.COMM_WORLD.Isend(new int[10], 1, 2, type, 1, 2601));
        Members.rejects("a receive of 1 item into an array of 4", () -> MPI.COMM_WORLD.Recv(new int[4], 0, 1, type, 1, 2602));
        Members.rejects("a receive of 2 items into an array of 10 at offset 1", () -> MPI.COMM_WORLD.Irecv(new int[10], 1, 2, type, 1, 2603));
        Members.rejects("a send of a type that starts 2 before the offset 1", () -> MPI.COMM_WORLD.Send(new int[10], 1, 1, before, 1, 2604));
        Members.rejects("a receive of a type that starts 2 before the offset 1", () -> MPI.COMM_WORLD.Recv(new int[10], 1, 1, before, 1, 2605));
    }
}
