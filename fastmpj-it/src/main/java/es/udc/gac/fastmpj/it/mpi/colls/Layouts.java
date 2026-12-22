package es.udc.gac.fastmpj.it.mpi.colls;

/**
 * Counts and displacements for the collectives with a different count per process ({@code Gatherv}, {@code Scatterv},
 * {@code Allgatherv}, {@code Alltoallv}): counts that grow with the rank, with some that are zero, and displacements
 * that leave gaps and, if asked, put the blocks in the reverse order, so that a library that assumes that the blocks follow
 * one another does not pass.
 */
final class Layouts
{
    private Layouts()
    {}

    /** {@code (rank + 1) * k} elements for each rank, but none for the ranks that are 1 modulo {@code zeroEvery} (0: no rank is empty). */
    static int[] counts(int size, int k, int zeroEvery)
    {
        int[] counts = new int[size];

        for(int rank = 0; rank < size; rank++)
            counts[rank] = zeroEvery > 0 && rank % zeroEvery == 1 ? 0 : (rank + 1) * k;

        return counts;
    }

    /** Where each block starts, with {@code gap} elements between consecutive ones, in rank order or in reverse order. */
    static int[] displs(int[] counts, int gap, boolean reversed)
    {
        int size = counts.length;
        int[] displs = new int[size];
        int position = 0;

        for(int i = 0; i < size; i++)
        {
            int rank = reversed ? size - 1 - i : i;

            displs[rank] = position;
            position += counts[rank] + gap;
        }

        return displs;
    }

    /** The number of elements that the blocks cover, gaps included. */
    static int span(int[] counts, int[] displs)
    {
        int span = 0;

        for(int rank = 0; rank < counts.length; rank++)
            span = Math.max(span, displs[rank] + counts[rank]);

        return span;
    }
}
