package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;
import mpi.Op;
import mpi.User_function;

/**
 * Reductions of derived types with the operations of the user (MPI-1.3 4.9.1 and 4.9.4, mpiJava 1.2 4.9): what the function combines is a whole item of the type, not its elements one by one:
 * it is called with the type that was passed to the reduction, the number of items, and arrays that hold the items as the type lays them out (the elements one extent apart, at the
 * displacements of the type, with gaps between them); {@code w[i] = u[i] o v[i]} for each item. The items are 2 x 2 matrices of longs that the type spreads over 4 elements (a vector with
 * gaps, an indexed whose elements are not in the order of the array, a contiguous type) and the operation is their product modulo a prime, which is associative and not commutative (so
 * the order of the ranks and the indivisibility of the items both matter), or their sum, which is commutative. The result of {@code Reduce}, {@code Allreduce}, {@code Scan} and
 * {@code Reduce_scatter} is checked against the matrices multiplied in the order of the ranks by this program, and the elements that the items do not pick are as they were. The predefined
 * operations accept a derived type too, element by element (an extension: MPI-1.3 4.9.1 says that they work only with the predefined types, and mpiJava 1.2 does not say), except the ones
 * of {@code MAXLOC} and {@code MINLOC}, which need the pair types.
 */
@MpiProgram(np = {1, 4, 6}, timeoutSeconds = 240)
public class DerivedUserOps
{
    private static final long MODULUS = 1_000_003L, UNTOUCHED = 77777L;
    private static final int SO = 3, RO = 4, SLACK = 3, MANY = 1 << 12;

    /** A type that holds a 2 x 2 matrix in each item: where its entries a, b, c, d are in an item, and the extent. */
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

        shapes.add(new Shape("a vector with gaps", Datatype.Vector(2, 2, 3, MPI.LONG), new int[] {0, 1, 3, 4}, 5));
        shapes.add(new Shape("an indexed whose elements are not in the order of the array", Datatype.Indexed(new int[] {2, 2}, new int[] {3, 0}, MPI.LONG), new int[] {3, 4, 0, 1}, 5));
        shapes.add(new Shape("a contiguous type", Datatype.Contiguous(4, MPI.LONG), new int[] {0, 1, 2, 3}, 4));
        // The extent is not the one of the elements: the markers put the bounds at -1 and 9
        shapes.add(new Shape("a struct with markers", Datatype.Struct(new int[] {1, 2, 2, 1}, new int[] {-1, 0, 3, 9}, new Datatype[] {MPI.LB, MPI.LONG, MPI.LONG, MPI.UB}), new int[] {0, 1, 3, 4}, 10));
        // Its first elements are before the offset of the buffer: the function has to see them there
        shapes.add(new Shape("an indexed that starts before its offset", Datatype.Indexed(new int[] {2, 2}, new int[] {3, -2}, MPI.LONG), new int[] {3, 4, -2, -1}, 7));

        return shapes;
    }

    /** The element k of the matrix of the item i of the process r. */
    private static long entry(int r, int i, int k)
    {
        return (r * 7 + i * 3 + k * 5) % 10 + 1;
    }

    private static long[] product(long[] a, long[] b)
    {
        return new long[] {(a[0] * b[0] + a[1] * b[2]) % MODULUS, (a[0] * b[1] + a[1] * b[3]) % MODULUS, (a[2] * b[0] + a[3] * b[2]) % MODULUS, (a[2] * b[1] + a[3] * b[3]) % MODULUS};
    }

    private static long[] sum(long[] a, long[] b)
    {
        return new long[] {a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3]};
    }

    private static long[] matrix(int r, int i)
    {
        return new long[] {entry(r, i, 0), entry(r, i, 1), entry(r, i, 2), entry(r, i, 3)};
    }

    /** The combination of the matrices of the item i of the processes {@code from} to {@code to}, in the order of the ranks. */
    private static long[] combine(boolean product, int from, int to, int i)
    {
        long[] result = matrix(from, i);

        for(int r = from + 1; r <= to; r++)
            result = product ? product(result, matrix(r, i)) : sum(result, matrix(r, i));

        return result;
    }

    /** The operation of the user: {@code inout = in x inout} or {@code inout = in + inout} for each of the items, read and written where the type has them. */
    private static Op operation(Shape shape, boolean product) throws MPIException
    {
        return new Op(new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
            {
                if(datatype != shape.type)
                    throw new MPIException("The function of the user was called with a datatype that is not the one of the reduction: " + datatype.Size() + " elements in an extent of " + datatype.Extent());

                long[] in = (long[]) invec, inout = (long[]) inoutvec;

                for(int i = 0; i < count; i++)
                {
                    long[] a = new long[4], b = new long[4];

                    for(int k = 0; k < 4; k++)
                    {
                        a[k] = in[inoffset + i * datatype.Extent() + shape.at[k]];
                        b[k] = inout[inoutoffset + i * datatype.Extent() + shape.at[k]];
                    }

                    long[] result = product ? product(a, b) : sum(a, b);

                    for(int k = 0; k < 4; k++)
                        inout[inoutoffset + i * datatype.Extent() + shape.at[k]] = result[k];
                }
            }
        }, !product);
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Shape shape : shapes())
            for(int mode = 0; mode < 2; mode++)
            {
                boolean product = mode == 0;
                Op op = operation(shape, product);
                String text = " of " + shape.name + " with " + (product ? "a product of matrices (not commutative)" : "a sum of matrices (commutative)");

                reduce(shape, op, product, 3, text);
                reduce(shape, op, product, MANY, text);
                reduceScatter(shape, op, product, text);
            }

        predefined();

        Check.done();
        MPI.Finalize();
    }

    /** The items of the process r in an array that has {@code UNTOUCHED} where no item has an element. */
    private static long[] input(Shape shape, int r, int items, int offset)
    {
        long[] array = new long[shape.room(items, offset)];

        java.util.Arrays.fill(array, UNTOUCHED);

        for(int i = 0; i < items; i++)
            for(int k = 0; k < 4; k++)
                array[offset + i * shape.extent + shape.at[k]] = entry(r, i, k);

        return array;
    }

    private static void expect(Shape shape, long[] array, int offset, int item, long[] matrix)
    {
        for(int k = 0; k < 4; k++)
            array[offset + item * shape.extent + shape.at[k]] = matrix[k];
    }

    private static void reduce(Shape shape, Op op, boolean product, int items, String text) throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank(), root = n - 1;
        String what = items + " items" + text;
        long[] mine = input(shape, me, items, SO), kept = mine.clone();

        // Reduce: the root has the combination of all of them
        long[] into = new long[shape.room(items, RO)], expected = new long[into.length];

        java.util.Arrays.fill(into, UNTOUCHED);
        java.util.Arrays.fill(expected, UNTOUCHED);

        for(int i = 0; i < items; i++)
            expect(shape, expected, RO, i, combine(product, 0, n - 1, i));

        comm.Reduce(mine, SO, into, RO, items, shape.type, op, root);
        Check.equal(kept, mine, "Reduce of " + what + ", the send buffer");
        Check.equal(me == root ? expected : fill(into.length), into, "Reduce of " + what);

        // Allreduce
        into = fill(into.length);
        comm.Allreduce(mine, SO, into, RO, items, shape.type, op);
        Check.equal(kept, mine, "Allreduce of " + what + ", the send buffer");
        Check.equal(expected, into, "Allreduce of " + what);

        // Scan: the processes 0 to r
        into = fill(into.length);
        expected = fill(into.length);

        for(int i = 0; i < items; i++)
            expect(shape, expected, RO, i, combine(product, 0, me, i));

        comm.Scan(mine, SO, into, RO, items, shape.type, op);
        Check.equal(kept, mine, "Scan of " + what + ", the send buffer");
        Check.equal(expected, into, "Scan of " + what);
    }

    private static long[] fill(int length)
    {
        long[] array = new long[length];

        java.util.Arrays.fill(array, UNTOUCHED);

        return array;
    }

    /** Each process gets 1 or 2 items of the combination of the vectors of all of them. */
    private static void reduceScatter(Shape shape, Op op, boolean product, String text) throws Exception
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

        long[] mine = input(shape, me, total, SO), kept = mine.clone();
        long[] into = fill(shape.room(counts[me], RO)), expected = fill(into.length);

        for(int i = 0; i < counts[me]; i++)
            expect(shape, expected, RO, i, combine(product, 0, n - 1, before + i));

        comm.Reduce_scatter(mine, SO, into, RO, counts, shape.type, op);
        Check.equal(kept, mine, "Reduce_scatter of" + text + ", the send buffer");
        Check.equal(expected, into, "Reduce_scatter of" + text);
    }

    /** The predefined operations combine the elements of the items of a derived type, one by one; MAXLOC needs the pair types and says so. */
    private static void predefined() throws Exception
    {
        Intracomm comm = MPI.COMM_WORLD;
        int n = comm.Size(), me = comm.Rank();
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT);

        gaps.Commit();

        int[] mine = new int[12], into = new int[12], expected = new int[12];
        int[] at = {0, 1, 3, 4};

        java.util.Arrays.fill(into, -1);
        java.util.Arrays.fill(expected, -1);

        for(int i = 0; i < 2; i++)
            for(int k = 0; k < 4; k++)
            {
                int position = 1 + 5 * i + at[k];
                int total = 0;

                mine[position] = 100 * me + 10 * i + k;

                for(int r = 0; r < n; r++)
                    total += 100 * r + 10 * i + k;

                expected[position] = total;
            }

        comm.Allreduce(mine, 1, into, 1, 2, gaps, MPI.SUM);
        Check.equal(expected, into, "Allreduce with MPI.SUM of 2 items of a vector with gaps");

        // Every process says it, whether the algorithm makes it combine something or not
        Members.rejects("MAXLOC with a vector of ints", () -> comm.Allreduce(mine, 1, new int[12], 1, 2, gaps, MPI.MAXLOC));
        Members.rejects("MINLOC with a vector of ints", () -> comm.Reduce(mine, 1, new int[12], 1, 2, gaps, MPI.MINLOC, 0));
    }
}
