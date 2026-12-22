package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;
import mpi.Op;
import mpi.User_function;

/**
 * Reductions of {@code MPI.OBJECT} (mpiJava 1.2 4.9 does not say which types a user function may get; the predefined operations refuse objects, which is checked by {@code OpTest}) with a
 * function of the user, on the type itself and on derived types of it: the function gets arrays of objects that hold the items as the type lays them out (MPI-1.3 4.9.4) and
 * the type of the reduction, and the result must follow the order of the ranks. The items are strings and the operation concatenates them with a comma, which is associative and not
 * commutative, so a result in another order, or with an element that was not combined, shows. {@code Reduce}, {@code Allreduce}, {@code Scan} and {@code Reduce_scatter}; the elements
 * of the buffers that no item picks are as they were.
 */
@MpiProgram(np = {1, 4, 6}, timeoutSeconds = 240)
public class DerivedObjectUserOps
{
    private static final String UNTOUCHED = "untouched";
    private static final int SO = 3, RO = 4, SLACK = 3;

    /** A type whose items have the elements at {@code at}, one extent apart. */
    private static final class Shape
    {
        final String name;
        final Datatype type;
        final int[] at;
        final int extent;

        Shape(String name, Datatype type, int[] at, int extent) throws MPIException
        {
            this.name = name;
            this.type = type;
            this.at = at;
            this.extent = extent;
            type.Commit();
        }

        int room(int items, int offset)
        {
            int last = 0;

            for(int p : at)
                last = Math.max(last, p);

            return offset + Math.max(0, items - 1) * extent + last + 1 + SLACK;
        }
    }

    private static List<Shape> shapes() throws MPIException
    {
        List<Shape> shapes = new ArrayList<>();

        shapes.add(new Shape("MPI.OBJECT", MPI.OBJECT, new int[] {0}, 1));
        shapes.add(new Shape("a vector of objects with gaps", Datatype.Vector(2, 2, 3, MPI.OBJECT), new int[] {0, 1, 3, 4}, 5));
        shapes.add(new Shape("an indexed of objects whose elements are not in the order of the array", Datatype.Indexed(new int[] {2, 1}, new int[] {3, 0}, MPI.OBJECT), new int[] {3, 4, 0}, 5));
        shapes.add(new Shape("a contiguous type of objects", Datatype.Contiguous(3, MPI.OBJECT), new int[] {0, 1, 2}, 3));
        // Its first elements are before the offset of the buffer: the function has to see them there
        shapes.add(new Shape("an indexed of objects that starts before its offset", Datatype.Indexed(new int[] {1, 2}, new int[] {3, -2}, MPI.OBJECT), new int[] {3, -2, -1}, 6));

        return shapes;
    }

    private static String entry(int r, int i, int k)
    {
        return "r" + r + "i" + i + "k" + k;
    }

    /** The combination of the entry k of the item i of the processes {@code from} to {@code to}, in the order of the ranks. */
    private static String combine(int from, int to, int i, int k)
    {
        StringBuilder text = new StringBuilder(entry(from, i, k));

        for(int r = from + 1; r <= to; r++)
            text.append(',').append(entry(r, i, k));

        return text.toString();
    }

    private static Op operation(Shape shape) throws MPIException
    {
        return new Op(new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
            {
                if(datatype != shape.type)
                    throw new MPIException("The function of the user was called with a datatype that is not the one of the reduction: " + datatype.Size() + " elements in an extent of " + datatype.Extent());

                Object[] in = (Object[]) invec, inout = (Object[]) inoutvec;

                for(int i = 0; i < count; i++)
                    for(int p : shape.at)
                    {
                        int a = inoffset + i * datatype.Extent() + p, b = inoutoffset + i * datatype.Extent() + p;

                        inout[b] = in[a] + "," + inout[b];
                    }
            }
        }, false);
    }

    private static Object[] fill(int length)
    {
        Object[] array = new Object[length];

        Arrays.fill(array, UNTOUCHED);

        return array;
    }

    private static Object[] input(Shape shape, int r, int items, int offset)
    {
        Object[] array = fill(shape.room(items, offset));

        for(int i = 0; i < items; i++)
            for(int k = 0; k < shape.at.length; k++)
                array[offset + i * shape.extent + shape.at[k]] = entry(r, i, k);

        return array;
    }

    private static void expect(Shape shape, Object[] array, int offset, int item, int from, int to)
    {
        for(int k = 0; k < shape.at.length; k++)
            array[offset + item * shape.extent + shape.at[k]] = combine(from, to, item, k);
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Shape shape : shapes())
        {
            Op op = operation(shape);

            reduce(shape, op, 3);
            reduceScatter(shape, op);
        }

        Check.done();
        MPI.Finalize();
    }

    private static void reduce(Shape shape, Op op, int items) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), root = n - 1;
        String what = items + " items of " + shape.name;
        Object[] mine = input(shape, me, items, SO), kept = mine.clone();
        Object[] into = fill(shape.room(items, RO)), expected = fill(into.length);

        for(int i = 0; i < items; i++)
            expect(shape, expected, RO, i, 0, n - 1);

        comm.Reduce(mine, SO, into, RO, items, shape.type, op, root);
        Check.equal(kept, mine, "Reduce of " + what + ", the send buffer");
        Check.equal(me == root ? expected : fill(into.length), into, "Reduce of " + what);

        into = fill(into.length);
        comm.Allreduce(mine, SO, into, RO, items, shape.type, op);
        Check.equal(kept, mine, "Allreduce of " + what + ", the send buffer");
        Check.equal(expected, into, "Allreduce of " + what);

        into = fill(into.length);
        expected = fill(into.length);

        for(int i = 0; i < items; i++)
            expect(shape, expected, RO, i, 0, me);

        comm.Scan(mine, SO, into, RO, items, shape.type, op);
        Check.equal(kept, mine, "Scan of " + what + ", the send buffer");
        Check.equal(expected, into, "Scan of " + what);
    }

    /** Each process gets 1 or 2 items of the combination of the vectors of all of them. */
    private static void reduceScatter(Shape shape, Op op) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        int[] counts = new int[n];
        int total = 0, before = 0;

        for(int r = 0; r < n; r++)
        {
            counts[r] = 1 + r % 2;
            total += counts[r];

            if(r < me)
                before += counts[r];
        }

        Object[] mine = input(shape, me, total, SO), kept = mine.clone();
        Object[] into = fill(shape.room(counts[me], RO)), expected = fill(into.length);

        // The item before + i of everybody ends up as the item i of this process
        for(int i = 0; i < counts[me]; i++)
            for(int k = 0; k < shape.at.length; k++)
                expected[RO + i * shape.extent + shape.at[k]] = combine(0, n - 1, before + i, k);

        comm.Reduce_scatter(mine, SO, into, RO, counts, shape.type, op);
        Check.equal(kept, mine, "Reduce_scatter of " + shape.name + ", the send buffer");
        Check.equal(expected, into, "Reduce_scatter of " + shape.name);
    }
}
