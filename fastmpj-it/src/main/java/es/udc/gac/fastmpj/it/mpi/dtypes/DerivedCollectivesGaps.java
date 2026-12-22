package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;
import mpi.Op;
import mpi.User_function;

/**
 * The collective operations with the derived types that are not a block of elements (MPI-1.3 4.2, 4.9 and 3.12.5, mpiJava 1.2 4.5 to 4.9): the block that a process sends is the elements that its
 * items pick from the buffer, one extent apart, in the order of the type; the block that a process receives is put where the items of its type go, the blocks of the processes follow each other
 * item after item (one extent apart) and the displacements of the {@code v} versions are in extents of the type of the receive (or of the send); what the items do not pick stays as it was.
 * What is expected is computed from the displacements of {@link Model}, element by element, and not with the library. The send side and the receive side may have different types if they have the same
 * signature: a vector with gaps against basic elements, basic elements against an indexed whose elements are not in the order of the array. The reductions use MPI.SUM, which combines the elements that the items pick one by one (an extension, see {@link DerivedUserOps}), and an operation of the user
 * that is not commutative (the one that keeps the contribution of the lowest rank and copies whole items as the type lays them out, which shows that the order of the contributions is the order of the ranks). A last group of messages is long enough to use the algorithms for long
 * messages.
 */
@MpiProgram(np = {1, 4, 6}, timeoutSeconds = 240)
public class DerivedCollectivesGaps
{
    /** The offsets of the send and of the receive buffers, and the elements that are left after the last item. */
    private static final int SO = 1, RO = 2, SLACK = 3;

    /** One side of an operation: the type, its model and how many items of it make up a unit of data, so that both sides of a case have the same signature. */
    private static final class Side
    {
        final Datatype type;
        final Model model;
        final int unit;

        Side(Datatype type, Model model, int unit)
        {
            this.type = type;
            this.model = model;
            this.unit = unit;
        }

        int size()
        {
            return model.size();
        }

        int extent()
        {
            return model.extent();
        }
    }

    private static final class Case
    {
        final String name;
        final Side send, recv;

        Case(String name, Side send, Side recv)
        {
            this.name = name;
            this.send = send;
            this.recv = recv;
        }
    }

    private static Datatype commit(Datatype type) throws MPIException
    {
        type.Commit();

        return type;
    }

    /** Vectors with gaps (4 elements in an extent of 5) and an indexed whose elements are in another order than the array (3 elements in an extent of 5, in the order 3, 4, 0). */
    private static List<Case> cases(Datatype base) throws MPIException
    {
        Model one = Model.basic();
        Side basic = new Side(base, one, 1);
        Datatype gaps = commit(Datatype.Vector(2, 2, 3, base)), shuffled = commit(Datatype.Indexed(new int[] {2, 1}, new int[] {3, 0}, base));
        Model gapsModel = Model.vector(2, 2, 3, one), shuffledModel = Model.indexed(new int[] {2, 1}, new int[] {3, 0}, one);
        List<Case> cases = new ArrayList<>();

        Datatype triple = commit(Datatype.Contiguous(3, base));

        // The markers change the extent: 2 elements in an extent of 4 that starts 1 before them
        int[] markerLengths = {1, 2, 1}, markerDisps = {-1, 0, 3};
        Datatype marked = commit(Datatype.Struct(markerLengths, markerDisps, new Datatype[] {MPI.LB, base, MPI.UB}));
        Model markedModel = Model.struct(markerLengths, markerDisps, new Model[] {Model.lbMarker(), one, Model.ubMarker()});

        cases.add(new Case("a vector on both sides", new Side(gaps, gapsModel, 1), new Side(gaps, gapsModel, 1)));
        cases.add(new Case("a struct with markers on both sides", new Side(marked, markedModel, 1), new Side(marked, markedModel, 1)));
        cases.add(new Case("a struct with markers to send and basic elements to receive", new Side(marked, markedModel, 1), new Side(base, one, 2)));
        cases.add(new Case("an indexed on both sides", new Side(shuffled, shuffledModel, 1), new Side(shuffled, shuffledModel, 1)));
        cases.add(new Case("a vector to send and basic elements to receive", new Side(gaps, gapsModel, 1), new Side(base, one, 4)));
        cases.add(new Case("basic elements to send and an indexed to receive", new Side(base, one, 3), new Side(shuffled, shuffledModel, 1)));
        // A block of elements is used in place: its extent is its size, and the types on each side differ in how they get there
        cases.add(new Case("a contiguous type on both sides", new Side(triple, Model.contiguous(3, one), 1), new Side(triple, Model.contiguous(3, one), 1)));
        cases.add(new Case("a contiguous type to send and a vector to receive", new Side(triple, Model.contiguous(3, one), 4), new Side(gaps, gapsModel, 3)));

        return cases;
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
            for(Case c : cases(base))
                for(int root : n == 1 ? new int[] {0} : new int[] {0, n - 1})
                    movement(c, base, root);

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE})
            for(Case c : cases(base))
                if(c.send.type == c.recv.type)
                    reductions(c, base, Math.min(1, MPI.COMM_WORLD.Size() - 1));

        large();

        Check.done();
        MPI.Finalize();
    }

    // ---- What the items of a type pick, computed from the model

    /** The elements of {@code items} items at {@code offset}, in the order of the message. */
    private static Object[] take(Model m, Object buf, int offset, int items)
    {
        Object[] elements = new Object[items * m.size()];
        int next = 0;

        for(int i = 0; i < items; i++)
            for(int d : m.disps)
                elements[next++] = Array.get(buf, offset + i * m.extent() + d);

        return elements;
    }

    /** Puts {@code items} items of elements, from {@code from} on, where the items at {@code offset} go. */
    private static void put(Model m, Object buf, int offset, int items, Object[] elements, int from)
    {
        int next = from;

        for(int i = 0; i < items; i++)
            for(int d : m.disps)
                Array.set(buf, offset + i * m.extent() + d, elements[next++]);
    }

    /** The length of an array that holds {@code items} items at {@code offset}, and some more. */
    private static int room(Model m, int offset, int items)
    {
        return offset + (items > 0 ? (items - 1) * m.extent() + m.maxDisp() + 1 : 0) + SLACK;
    }

    private static Object[] slice(Object[] all, int from, int to)
    {
        Object[] part = new Object[to - from];

        System.arraycopy(all, from, part, 0, part.length);

        return part;
    }

    private static Object[] concat(List<Object[]> parts)
    {
        int total = 0;

        for(Object[] part : parts)
            total += part.length;

        Object[] all = new Object[total];
        int next = 0;

        for(Object[] part : parts)
        {
            System.arraycopy(part, 0, all, next, part.length);
            next += part.length;
        }

        return all;
    }

    private static Object copy(Object array)
    {
        int length = Array.getLength(array);
        Object copy = Array.newInstance(array.getClass().getComponentType(), length);

        System.arraycopy(array, 0, copy, 0, length);

        return copy;
    }

    private static void same(Datatype base, Object expected, Object actual, String what)
    {
        Check.equal(Array.getLength(expected), Array.getLength(actual), what + ": length of the array");
        Values.equal(base, expected, 0, actual, 0, Array.getLength(expected), what);
    }

    private static int sum(int[] values)
    {
        int total = 0;

        for(int value : values)
            total += value;

        return total;
    }

    /** Where each block starts, in units, with a gap of one unit after each one. */
    private static int[] spaced(int[] units)
    {
        int[] displs = new int[units.length];
        int at = 0;

        for(int i = 0; i < units.length; i++)
        {
            displs[i] = at;
            at += units[i] + 1;
        }

        return displs;
    }

    private static int span(int[] counts, int[] displs)
    {
        int span = 0;

        for(int i = 0; i < counts.length; i++)
            span = Math.max(span, displs[i] + counts[i]);

        return span;
    }

    private static int[] times(int[] values, int factor)
    {
        int[] scaled = new int[values.length];

        for(int i = 0; i < values.length; i++)
            scaled[i] = values[i] * factor;

        return scaled;
    }

    // ---- The operations that move data

    private static void movement(Case c, Datatype base, int root) throws Exception
    {
        String text = " of " + Values.name(base) + " with " + c.name + ", root " + root;

        bcast(c, base, root, text);
        gather(c, base, root, text, false);
        gather(c, base, root, text, true);
        gatherv(c, base, root, text, false);
        gatherv(c, base, root, text, true);
        scatter(c, base, root, text);
        scatterv(c, base, root, text);
        alltoall(c, base, text);
        alltoallv(c, base, text);
    }

    private static void bcast(Case c, Datatype base, int root, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int me = comm.Rank(), units = 2;
        int sendCount = units * c.send.unit, recvCount = units * c.recv.unit;
        Object source = Values.make(base, room(c.send.model, SO, sendCount), 11);
        Object[] message = take(c.send.model, source, SO, sendCount);

        if(me == root)
        {
            Object mine = copy(source);

            comm.Bcast(mine, SO, sendCount, c.send.type, root);
            same(base, source, mine, "Bcast" + text + ", the buffer of the root");
        }
        else
        {
            Object buf = Values.make(base, room(c.recv.model, SO, recvCount), 77), expected = copy(buf);

            put(c.recv.model, expected, SO, recvCount, message, 0);
            comm.Bcast(buf, SO, recvCount, c.recv.type, root);
            same(base, expected, buf, "Bcast" + text);
        }
    }

    /** {@code all}: Allgather, which every process receives, instead of Gather. */
    private static void gather(Case c, Datatype base, int root, String text, boolean all) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), units = 2;
        int sendCount = units * c.send.unit, recvCount = units * c.recv.unit;
        Object mine = Values.make(base, room(c.send.model, SO, sendCount), 100 + me), kept = copy(mine);
        List<Object[]> blocks = new ArrayList<>();

        for(int r = 0; r < n; r++)
            blocks.add(take(c.send.model, Values.make(base, room(c.send.model, SO, sendCount), 100 + r), SO, sendCount));

        Object into = Values.make(base, room(c.recv.model, RO, n * recvCount), 77), expected = copy(into);
        String what = (all ? "Allgather" : "Gather") + text;

        put(c.recv.model, expected, RO, n * recvCount, concat(blocks), 0);

        // What the other processes have as the receive buffer of a Gather is not looked at
        Object target = all || me == root ? into : Values.blank(base, 1);

        if(all)
            comm.Allgather(mine, SO, sendCount, c.send.type, into, RO, recvCount, c.recv.type);
        else
            comm.Gather(mine, SO, sendCount, c.send.type, target, RO, recvCount, c.recv.type, root);

        same(base, kept, mine, what + ", the send buffer");

        if(all || me == root)
            same(base, expected, into, what);
    }

    private static void gatherv(Case c, Datatype base, int root, String text, boolean all) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        int[] units = new int[n];

        for(int r = 0; r < n; r++)
            units[r] = (r + 1) % 4;

        int[] recvCounts = times(units, c.recv.unit), recvDispls = times(spaced(units), c.recv.unit);
        int sendCount = units[me] * c.send.unit;
        Object mine = Values.make(base, room(c.send.model, SO, sendCount), 100 + me), kept = copy(mine);
        Object into = Values.make(base, room(c.recv.model, RO, span(recvCounts, recvDispls)), 77), expected = copy(into);
        String what = (all ? "Allgatherv" : "Gatherv") + text;

        for(int r = 0; r < n; r++)
        {
            Object theirs = Values.make(base, room(c.send.model, SO, units[r] * c.send.unit), 100 + r);

            put(c.recv.model, expected, RO + recvDispls[r] * c.recv.extent(), recvCounts[r], take(c.send.model, theirs, SO, units[r] * c.send.unit), 0);
        }

        Object target = all || me == root ? into : Values.blank(base, 1);

        if(all)
            comm.Allgatherv(mine, SO, sendCount, c.send.type, into, RO, recvCounts, recvDispls, c.recv.type);
        else
            comm.Gatherv(mine, SO, sendCount, c.send.type, target, RO, recvCounts, recvDispls, c.recv.type, root);

        same(base, kept, mine, what + ", the send buffer");

        if(all || me == root)
            same(base, expected, into, what);
    }

    private static void scatter(Case c, Datatype base, int root, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), units = 2;
        int sendCount = units * c.send.unit, recvCount = units * c.recv.unit;
        Object source = Values.make(base, room(c.send.model, SO, n * sendCount), 31), kept = copy(source);
        Object[] all = take(c.send.model, source, SO, n * sendCount);
        Object into = Values.make(base, room(c.recv.model, RO, recvCount), 77), expected = copy(into);
        int per = sendCount * c.send.size();

        put(c.recv.model, expected, RO, recvCount, slice(all, me * per, (me + 1) * per), 0);

        // What the other processes send is not looked at
        Object sent = me == root ? source : Values.blank(base, 1);

        comm.Scatter(sent, SO, sendCount, c.send.type, into, RO, recvCount, c.recv.type, root);

        if(me == root)
            same(base, kept, source, "Scatter" + text + ", the send buffer of the root");

        same(base, expected, into, "Scatter" + text);
    }

    private static void scatterv(Case c, Datatype base, int root, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        int[] units = new int[n];

        for(int r = 0; r < n; r++)
            units[r] = (r + 2) % 4;

        int[] sendCounts = times(units, c.send.unit), sendDispls = times(spaced(units), c.send.unit);
        int recvCount = units[me] * c.recv.unit;
        Object source = Values.make(base, room(c.send.model, SO, span(sendCounts, sendDispls)), 41), kept = copy(source);
        Object into = Values.make(base, room(c.recv.model, RO, recvCount), 77), expected = copy(into);

        put(c.recv.model, expected, RO, recvCount, take(c.send.model, source, SO + sendDispls[me] * c.send.extent(), sendCounts[me]), 0);

        Object sent = me == root ? source : Values.blank(base, 1);

        comm.Scatterv(sent, SO, sendCounts, sendDispls, c.send.type, into, RO, recvCount, c.recv.type, root);

        if(me == root)
            same(base, kept, source, "Scatterv" + text + ", the send buffer of the root");

        same(base, expected, into, "Scatterv" + text);
    }

    private static void alltoall(Case c, Datatype base, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), units = 2;
        int sendCount = units * c.send.unit, recvCount = units * c.recv.unit;
        Object mine = Values.make(base, room(c.send.model, SO, n * sendCount), 100 + me), kept = copy(mine);
        Object into = Values.make(base, room(c.recv.model, RO, n * recvCount), 77), expected = copy(into);
        int per = sendCount * c.send.size();
        List<Object[]> blocks = new ArrayList<>();

        for(int r = 0; r < n; r++)
        {
            Object[] theirs = take(c.send.model, Values.make(base, room(c.send.model, SO, n * sendCount), 100 + r), SO, n * sendCount);

            blocks.add(slice(theirs, me * per, (me + 1) * per));
        }

        put(c.recv.model, expected, RO, n * recvCount, concat(blocks), 0);
        comm.Alltoall(mine, SO, sendCount, c.send.type, into, RO, recvCount, c.recv.type);
        same(base, kept, mine, "Alltoall" + text + ", the send buffer");
        same(base, expected, into, "Alltoall" + text);
    }

    /** The units that the process {@code from} sends to the process {@code to}: some are empty. */
    private static int pair(int from, int to)
    {
        return (from + 2 * to) % 3;
    }

    private static void alltoallv(Case c, Datatype base, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        int[] sentUnits = new int[n], receivedUnits = new int[n];

        for(int r = 0; r < n; r++)
        {
            sentUnits[r] = pair(me, r);
            receivedUnits[r] = pair(r, me);
        }

        int[] sendCounts = times(sentUnits, c.send.unit), sendDispls = times(spaced(sentUnits), c.send.unit);
        int[] recvCounts = times(receivedUnits, c.recv.unit), recvDispls = times(spaced(receivedUnits), c.recv.unit);
        Object mine = Values.make(base, room(c.send.model, SO, span(sendCounts, sendDispls)), 100 + me), kept = copy(mine);
        Object into = Values.make(base, room(c.recv.model, RO, span(recvCounts, recvDispls)), 77), expected = copy(into);

        for(int r = 0; r < n; r++)
        {
            int[] theirUnits = new int[n];

            for(int j = 0; j < n; j++)
                theirUnits[j] = pair(r, j);

            int[] theirCounts = times(theirUnits, c.send.unit), theirDispls = times(spaced(theirUnits), c.send.unit);
            Object theirs = Values.make(base, room(c.send.model, SO, span(theirCounts, theirDispls)), 100 + r);

            put(c.recv.model, expected, RO + recvDispls[r] * c.recv.extent(), recvCounts[r], take(c.send.model, theirs, SO + theirDispls[me] * c.send.extent(), theirCounts[me]), 0);
        }

        comm.Alltoallv(mine, SO, sendCounts, sendDispls, c.send.type, into, RO, recvCounts, recvDispls, c.recv.type);
        same(base, kept, mine, "Alltoallv" + text + ", the send buffer");
        same(base, expected, into, "Alltoallv" + text);
    }

    // ---- The reductions

    /** The contribution of the lowest rank wins: associative, not commutative, and it does not depend on the type of the elements. It copies the items as the type of the reduction lays them out. */
    private static Op first(Model m) throws MPIException
    {
        return new Op(new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
            {
                for(int i = 0; i < count; i++)
                    for(int d : m.disps)
                        System.arraycopy(invec, inoffset + i * datatype.Extent() + d, inoutvec, inoutoffset + i * datatype.Extent() + d, 1);
            }
        }, false);
    }

    private static Object add(Object a, Object b)
    {
        return a instanceof Integer ? (Object) ((Integer) a + (Integer) b) : (Object) ((Double) a + (Double) b);
    }

    /** The combination of the contributions of the processes {@code from} to {@code to}, element by element, with the sum or with FIRST. */
    private static Object[] combine(List<Object[]> contributions, int from, int to, boolean first)
    {
        Object[] result = contributions.get(from).clone();

        if(!first)
            for(int r = from + 1; r <= to; r++)
                for(int k = 0; k < result.length; k++)
                    result[k] = add(result[k], contributions.get(r)[k]);

        return result;
    }

    private static void reductions(Case c, Datatype base, int root) throws Exception
    {
        for(int op = 0; op < 2; op++)
            reductions(c, base, root, op == 1);
    }

    private static void reductions(Case c, Datatype base, int root, boolean first) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        Side side = c.send;
        Model m = side.model;
        Datatype type = side.type;
        Op op = first ? first(m) : MPI.SUM;

        if(first && base != MPI.INT)
            return;

        String text = " of " + Values.name(base) + " with " + c.name + (first ? " and an operation that is not commutative" : " and MPI.SUM");
        int count = 2;

        // Reduce and Allreduce: the contributions are the elements that the items pick, and the result goes to where the items of the receive buffer are
        List<Object[]> contributions = new ArrayList<>();

        for(int r = 0; r < n; r++)
            contributions.add(take(m, Values.make(base, room(m, SO, count), 100 + r), SO, count));

        Object mine = Values.make(base, room(m, SO, count), 100 + me), kept = copy(mine);
        Object into = Values.make(base, room(m, RO, count), 77), expected = copy(into);

        put(m, expected, RO, count, combine(contributions, 0, n - 1, first), 0);
        comm.Reduce(mine, SO, into, RO, count, type, op, root);
        same(base, kept, mine, "Reduce" + text + ", the send buffer");

        // The receive buffer is only significant at the root: the others are not written
        same(base, me == root ? expected : Values.make(base, room(m, RO, count), 77), into, "Reduce" + text);

        into = Values.make(base, room(m, RO, count), 77);
        comm.Allreduce(mine, SO, into, RO, count, type, op);
        same(base, kept, mine, "Allreduce" + text + ", the send buffer");
        same(base, expected, into, "Allreduce" + text);

        // Scan: the process r gets the combination of the contributions of the processes 0 to r
        into = Values.make(base, room(m, RO, count), 77);
        expected = copy(into);
        put(m, expected, RO, count, combine(contributions, 0, me, first), 0);
        comm.Scan(mine, SO, into, RO, count, type, op);
        same(base, kept, mine, "Scan" + text + ", the send buffer");
        same(base, expected, into, "Scan" + text);

        // Reduce_scatter: the result of 1 or 2 items for each process is a part of the combination of the vectors of all of them
        int[] counts = new int[n];

        for(int r = 0; r < n; r++)
            counts[r] = 1 + r % 2;

        int total = sum(counts), before = 0;

        for(int r = 0; r < me; r++)
            before += counts[r];

        List<Object[]> vectors = new ArrayList<>();

        for(int r = 0; r < n; r++)
            vectors.add(take(m, Values.make(base, room(m, SO, total), 100 + r), SO, total));

        Object[] result = combine(vectors, 0, n - 1, first);
        Object vector = Values.make(base, room(m, SO, total), 100 + me), keptVector = copy(vector);

        into = Values.make(base, room(m, RO, counts[me]), 77);
        expected = copy(into);
        put(m, expected, RO, counts[me], slice(result, before * m.size(), (before + counts[me]) * m.size()), 0);
        comm.Reduce_scatter(vector, SO, into, RO, counts, type, op);
        same(base, keptVector, vector, "Reduce_scatter" + text + ", the send buffer");
        same(base, expected, into, "Reduce_scatter" + text);
    }

    // ---- Messages long enough for the algorithms of long messages

    private static void large() throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), items = 1 << 15;
        Datatype base = MPI.INT;
        Model m = Model.vector(2, 2, 3, Model.basic());
        Datatype type = commit(Datatype.Vector(2, 2, 3, base));
        Object source = Values.make(base, room(m, SO, items), 11);
        Object[] message = take(m, source, SO, items);

        Object buf = me == 0 ? copy(source) : Values.make(base, room(m, SO, items), 77), expected = Values.make(base, room(m, SO, items), 77);

        put(m, expected, SO, items, message, 0);
        comm.Bcast(buf, SO, items, type, 0);
        same(base, me == 0 ? source : expected, buf, "Bcast of " + items + " items of a vector with gaps");

        Object mine = Values.make(base, room(m, SO, items), 100 + me), into = Values.make(base, room(m, RO, n * items), 77);
        List<Object[]> blocks = new ArrayList<>();

        for(int r = 0; r < n; r++)
            blocks.add(take(m, Values.make(base, room(m, SO, items), 100 + r), SO, items));

        expected = copy(into);
        put(m, expected, RO, n * items, concat(blocks), 0);
        comm.Allgather(mine, SO, items, type, into, RO, items, type);
        same(base, expected, into, "Allgather of " + items + " items of a vector with gaps");

        into = Values.make(base, room(m, RO, items), 77);
        expected = copy(into);
        put(m, expected, RO, items, combine(blocks, 0, n - 1, false), 0);
        comm.Allreduce(mine, SO, into, RO, items, type, MPI.SUM);
        same(base, expected, into, "Allreduce of " + items + " items of a vector with gaps");
    }
}
