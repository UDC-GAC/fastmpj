package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.util.ArrayList;
import java.util.List;

/**
 * A datatype as mpiJava 1.2 defines it (section 3.12): a sequence of displacements in units of the index of the buffer array, and the sets of
 * pseudo-displacements of the markers {@code MPI.LB} and {@code MPI.UB}. The constructors apply the formulas of the specification to the model of
 * the old type, so what the programs expect of {@code Size}, {@code Lb}, {@code Ub}, {@code Extent} and of the elements that a message takes does not
 * come from the library that is tested.
 */
final class Model
{
    final int[] disps;
    private final int[] lbDisps, ubDisps;

    private Model(List<Integer> disps, List<Integer> lbDisps, List<Integer> ubDisps)
    {
        this.disps = toArray(disps);
        this.lbDisps = toArray(lbDisps);
        this.ubDisps = toArray(ubDisps);
    }

    /** A basic type other than the markers: one element at 0. */
    static Model basic()
    {
        return new Model(List.of(0), List.of(), List.of());
    }

    static Model lbMarker()
    {
        return new Model(List.of(), List.of(0), List.of());
    }

    static Model ubMarker()
    {
        return new Model(List.of(), List.of(), List.of(0));
    }

    /** {@code count} copies one extent apart (MPI_TYPE_CONTIGUOUS). */
    static Model contiguous(int count, Model old)
    {
        int[] at = new int[count];

        for(int i = 0; i < count; i++)
            at[i] = i * old.extent();

        return place(old, at);
    }

    /** {@code count} blocks of {@code blocklength} copies, {@code stride} extents between the starts of the blocks (MPI_TYPE_VECTOR). */
    static Model vector(int count, int blocklength, int stride, Model old)
    {
        return hvector(count, blocklength, stride * old.extent(), old);
    }

    /** The same with the stride in units of the index of the buffer (MPI_TYPE_HVECTOR in mpiJava). */
    static Model hvector(int count, int blocklength, int stride, Model old)
    {
        List<Integer> at = new ArrayList<>();

        for(int i = 0; i < count; i++)
            for(int j = 0; j < blocklength; j++)
                at.add(i * stride + j * old.extent());

        return place(old, toArray(at));
    }

    /** Blocks of copies with displacements in extents of the old type (MPI_TYPE_INDEXED). */
    static Model indexed(int[] blocklengths, int[] displacements, Model old)
    {
        int[] bytes = new int[displacements.length];

        for(int i = 0; i < bytes.length; i++)
            bytes[i] = displacements[i] * old.extent();

        return hindexed(blocklengths, bytes, old);
    }

    /** Blocks of copies with displacements in units of the index of the buffer (MPI_TYPE_HINDEXED in mpiJava). */
    static Model hindexed(int[] blocklengths, int[] displacements, Model old)
    {
        List<Integer> at = new ArrayList<>();

        for(int i = 0; i < blocklengths.length; i++)
            for(int j = 0; j < blocklengths[i]; j++)
                at.add(displacements[i] + j * old.extent());

        return place(old, toArray(at));
    }

    /** Blocks of copies of different types (MPI_TYPE_STRUCT). */
    static Model struct(int[] blocklengths, int[] displacements, Model[] types)
    {
        List<Integer> disps = new ArrayList<>(), lbs = new ArrayList<>(), ubs = new ArrayList<>();

        for(int i = 0; i < blocklengths.length; i++)
            for(int j = 0; j < blocklengths[i]; j++)
            {
                int at = displacements[i] + j * types[i].extent();

                add(disps, types[i].disps, at);
                add(lbs, types[i].lbDisps, at);
                add(ubs, types[i].ubDisps, at);
            }

        return new Model(disps, lbs, ubs);
    }

    /** The old type at each of the positions, in that order. */
    private static Model place(Model old, int[] at)
    {
        List<Integer> disps = new ArrayList<>(), lbs = new ArrayList<>(), ubs = new ArrayList<>();

        for(int position : at)
        {
            add(disps, old.disps, position);
            add(lbs, old.lbDisps, position);
            add(ubs, old.ubDisps, position);
        }

        return new Model(disps, lbs, ubs);
    }

    private static void add(List<Integer> to, int[] values, int shift)
    {
        for(int value : values)
            to.add(value + shift);
    }

    /** The total number of elements of the type: the length of the sequence of displacements. */
    int size()
    {
        return disps.length;
    }

    /** The least element of the markers of the lower bound or, if there are none, of every displacement. */
    int lb()
    {
        return lbDisps.length > 0 ? min(lbDisps) : min(all());
    }

    /** The greatest element of the markers of the upper bound or, if there are none, one more than the greatest of every displacement. */
    int ub()
    {
        return ubDisps.length > 0 ? max(ubDisps) : max(all()) + 1;
    }

    int extent()
    {
        return ub() - lb();
    }

    /** The least and the greatest displacement of the elements that the type has. */
    int minDisp()
    {
        return min(disps);
    }

    int maxDisp()
    {
        return max(disps);
    }

    private int[] all()
    {
        int[] all = new int[disps.length + lbDisps.length + ubDisps.length];

        System.arraycopy(disps, 0, all, 0, disps.length);
        System.arraycopy(lbDisps, 0, all, disps.length, lbDisps.length);
        System.arraycopy(ubDisps, 0, all, disps.length + lbDisps.length, ubDisps.length);

        return all;
    }

    private static int min(int[] values)
    {
        int min = Integer.MAX_VALUE;

        for(int v : values)
            min = Math.min(min, v);

        return min;
    }

    private static int max(int[] values)
    {
        int max = Integer.MIN_VALUE;

        for(int v : values)
            max = Math.max(max, v);

        return max;
    }

    private static int[] toArray(List<Integer> list)
    {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }
}
