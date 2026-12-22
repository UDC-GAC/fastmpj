package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Cartcomm;
import mpi.MPI;

/**
 * {@code MPI_Cart_coords} and {@code MPI_Cart_rank} (MPI-1.3 6.2 and 6.5.4; mpiJava 1.2 {@code Cartcomm.Coords}, {@code Cartcomm.Rank}): the numbering of the
 * processes is row-major, so in a grid of 2 by 2 the process (0,1) is the rank 1 and (1,0) the rank 2; a coordinate that is out of range in a
 * periodic dimension is brought back into it, and it is an error in one that is not; a rank that the communicator does not have is an error.
 */
@MpiProgram(np = {1, 4, 6, 8})
public class CartCoordsRank
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        for(int[] dims : Grid.grids(n, 3))
            for(int pattern = 0; pattern < 3; pattern++)
            {
                boolean[] periods = Grid.periods(pattern, dims.length);
                Cartcomm cart = MPI.COMM_WORLD.Create_cart(dims, periods, false);
                String what = "the grid " + Arrays.toString(dims) + " with periods " + Arrays.toString(periods);

                for(int rank = 0; rank < n; rank++)
                {
                    int[] coords = cart.Coords(rank);

                    Check.equal(Grid.coords(rank, dims), coords, what + ": the coordinates of the rank " + rank);
                    Check.equal(rank, cart.Rank(coords), what + ": the rank of the coordinates " + Arrays.toString(coords));
                }

                outOfRange(what, cart, dims, periods);

                final int size = n;

                Members.rejects(what + ": the coordinates of a rank that is the size", () -> cart.Coords(size));
                Members.rejects(what + ": the coordinates of a negative rank", () -> cart.Coords(-1));
            }

        // The example of the standard: four processes in a grid of 2 by 2
        if(n == 4)
        {
            Cartcomm grid = MPI.COMM_WORLD.Create_cart(new int[] {2, 2}, new boolean[] {false, false}, false);

            Check.equal(0, grid.Rank(new int[] {0, 0}), "the rank of (0,0)");
            Check.equal(1, grid.Rank(new int[] {0, 1}), "the rank of (0,1)");
            Check.equal(2, grid.Rank(new int[] {1, 0}), "the rank of (1,0)");
            Check.equal(3, grid.Rank(new int[] {1, 1}), "the rank of (1,1)");
        }

        Check.done();
        MPI.Finalize();
    }

    private static void outOfRange(String what, Cartcomm cart, int[] dims, boolean[] periods) throws Exception
    {
        int[] coords = Grid.coords(cart.Rank(), dims);

        for(int dim = 0; dim < dims.length; dim++)
            for(int shift : new int[] {-1, 1, dims[dim], -dims[dim], 2 * dims[dim] + 1, -2 * dims[dim] - 1})
            {
                int[] moved = coords.clone();

                moved[dim] += shift;

                if(periods[dim])
                {
                    int[] wrapped = coords.clone();

                    wrapped[dim] = Math.floorMod(moved[dim], dims[dim]);
                    Check.equal(Grid.rank(wrapped, dims), cart.Rank(moved), what + ": the rank of the coordinates " + Arrays.toString(moved) + " in a periodic dimension");
                }
                else if(moved[dim] < 0 || moved[dim] >= dims[dim])
                    Members.rejects(what + ": the coordinates " + Arrays.toString(moved) + " in a dimension that is not periodic", () -> cart.Rank(moved));
            }
    }
}
