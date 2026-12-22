package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Cartcomm;
import mpi.MPI;
import mpi.MPIException;

/**
 * {@code MPI_Dims_create} (MPI-1.3 6.5.2; mpiJava 1.2 {@code Cartcomm.Dims_create}): the entries that are 0 are set so that the product of all is the
 * number of nodes, the entries that are positive are not touched, the ones that are set are as close to each other as possible and
 * in non-increasing order; a negative entry, or a number of nodes that is not a multiple of the product of the positive ones, is an
 * error. The examples of the standard are checked as they are, and for the rest the result is compared with the best that there is,
 * found by trying every way to split the nodes.
 */
@MpiProgram(np = {1})
public class DimsCreate
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        // Example 6.1 of the standard
        dims("Example 6.1, 6 nodes in (0,0)", 6, new int[] {0, 0}, 3, 2);
        dims("Example 6.1, 7 nodes in (0,0)", 7, new int[] {0, 0}, 7, 1);
        dims("Example 6.1, 6 nodes in (0,3,0)", 6, new int[] {0, 3, 0}, 2, 3, 1);
        Members.rejects("Example 6.1, 7 nodes in (0,3,0)", () -> Cartcomm.Dims_create(7, new int[] {0, 3, 0}));

        for(int nnodes = 1; nnodes <= 64; nnodes++)
            for(int ndims = 1; ndims <= 4; ndims++)
            {
                check(nnodes, new int[ndims]);

                // One entry that is fixed, in each position and with each divisor
                for(int fixedAt = 0; fixedAt < ndims; fixedAt++)
                    for(int d = 1; d <= nnodes; d++)
                        if(nnodes % d == 0 && (ndims > 1 || d == nnodes))
                        {
                            int[] dims = new int[ndims];

                            dims[fixedAt] = d;
                            check(nnodes, dims);
                        }
            }

        // Every entry fixed: nothing to do if they make the nodes
        dims("all fixed, 6 nodes in (2,3)", 6, new int[] {2, 3}, 2, 3);
        Members.rejects("all fixed and the product is not the number of nodes", () -> Cartcomm.Dims_create(6, new int[] {2, 2}));
        Members.rejects("a negative entry", () -> Cartcomm.Dims_create(6, new int[] {-2, 0}));
        Members.rejects("a number of nodes that is not a multiple of the entries that are fixed", () -> Cartcomm.Dims_create(6, new int[] {4, 0}));
        Members.rejects("a number of nodes that is not a multiple of the entries that are fixed, in three dimensions", () -> Cartcomm.Dims_create(10, new int[] {0, 3, 0}));

        Check.done();
        MPI.Finalize();
    }

    private static void dims(String what, int nnodes, int[] dims, int... expected) throws Exception
    {
        Cartcomm.Dims_create(nnodes, dims);
        Check.equal(expected, dims, what);
    }

    /** The result for {@code nnodes} and the {@code dims} given: the fixed entries are the same, the free ones multiply to what is left, go down and are the closest possible. */
    private static void check(int nnodes, int[] given) throws Exception
    {
        int[] dims = given.clone();
        String what = nnodes + " nodes in " + java.util.Arrays.toString(given);

        try
        {
            Cartcomm.Dims_create(nnodes, dims);
        }
        catch(MPIException e)
        {
            Check.fail(what + ": " + e.getMessage());
        }

        int fixed = 1, free = 0;

        for(int d : given)
            if(d > 0)
                fixed *= d;
            else
                free++;

        List<Integer> set = new ArrayList<>();

        for(int i = 0; i < dims.length; i++)
            if(given[i] > 0)
                Check.equal(given[i], dims[i], what + ": the entry " + i + " that is fixed");
            else
                set.add(dims[i]);

        int product = fixed;

        for(int d : set)
        {
            Check.that(d >= 1, what + ": an entry that is not positive: " + java.util.Arrays.toString(dims));
            product *= d;
        }

        Check.equal(nnodes, product, what + ": the product of " + java.util.Arrays.toString(dims));

        for(int i = 1; i < set.size(); i++)
            Check.that(set.get(i - 1) >= set.get(i), what + ": the entries that are set are not in non-increasing order: " + java.util.Arrays.toString(dims));

        if(free > 0)
        {
            int spread = set.get(0) - set.get(set.size() - 1);

            Check.equal(smallestSpread(nnodes / fixed, free), spread, what + ": the difference between the largest and the smallest entry that were set, " + java.util.Arrays.toString(dims));
        }
    }

    /** The smallest difference between the largest and the smallest of {@code k} numbers (at least 1) that multiply to {@code m}. */
    private static int smallestSpread(int m, int k)
    {
        return best(m, k, m, -1);
    }

    /** {@code first} is the largest number that has been chosen, or -1: the numbers go down, so the last one is the smallest. */
    private static int best(int left, int parts, int max, int first)
    {
        if(parts == 1)
            return left <= max ? (first < 0 ? 0 : first - left) : Integer.MAX_VALUE;

        int best = Integer.MAX_VALUE;

        for(int d = Math.min(left, max); d >= 1; d--)
            if(left % d == 0)
                best = Math.min(best, best(left / d, parts - 1, d, first < 0 ? d : first));

        return best;
    }
}
