package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.ArrayList;
import java.util.List;

/**
 * What the Cartesian programs compare a communicator with: the numbering of the processes of a grid is row-major (MPI-1.3 6.2), so the
 * last coordinate is the one that changes first.
 */
final class Grid
{
    private Grid()
    {}

    static int product(int[] dims)
    {
        int product = 1;

        for(int dim : dims)
            product *= dim;

        return product;
    }

    static int[] coords(int rank, int[] dims)
    {
        int[] coords = new int[dims.length];

        for(int i = dims.length - 1; i >= 0; i--)
        {
            coords[i] = rank % dims[i];
            rank /= dims[i];
        }

        return coords;
    }

    static int rank(int[] coords, int[] dims)
    {
        int rank = 0;

        for(int i = 0; i < dims.length; i++)
            rank = rank * dims[i] + coords[i];

        return rank;
    }

    /** Every grid of one, two or {@code maxDims} dimensions with {@code n} positions: the dimensions in every order, a dimension of 1 included. */
    static List<int[]> grids(int n, int maxDims)
    {
        List<int[]> out = new ArrayList<>();

        for(int ndims = 1; ndims <= maxDims; ndims++)
            fill(n, ndims, new int[ndims], 0, out);

        return out;
    }

    private static void fill(int left, int ndims, int[] dims, int at, List<int[]> out)
    {
        if(at == ndims - 1)
        {
            dims[at] = left;
            out.add(dims.clone());

            return;
        }

        for(int d = 1; d <= left; d++)
            if(left % d == 0)
            {
                dims[at] = d;
                fill(left / d, ndims, dims, at + 1, out);
            }
    }

    /** 0: no dimension is periodic, 1: all are, 2: every other one, from the first. */
    static boolean[] periods(int pattern, int ndims)
    {
        boolean[] periods = new boolean[ndims];

        for(int i = 0; i < ndims; i++)
            periods[i] = pattern == 1 || pattern == 2 && i % 2 == 0;

        return periods;
    }
}
