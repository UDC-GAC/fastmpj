package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.comm.Comms;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.CartParms;
import mpi.Cartcomm;
import mpi.MPI;

/**
 * {@code MPI_Cart_sub} (MPI-1.3 6.5.6; mpiJava 1.2 {@code Cartcomm.Sub}): the processes that have the same coordinates in the dimensions that are
 * dropped make a communicator, each with the grid of the dimensions that are kept (and their periods), ranked in the same row-major order; in
 * a grid of 2 by 3 by 4 with the first and the last kept there are three communicators of 8 processes, and with only the last, six of 4. When every dimension is dropped each process is alone, in a
 * grid of one dimension of size one (the standard does not say; FastMPJ 1.0 and MPJ Express do the same).
 * Every pattern of dimensions is made in every grid that the processes can make.
 */
@MpiProgram(np = {4, 6, 8})
public class CartSub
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

                for(int mask = 0; mask < 1 << dims.length; mask++)
                {
                    boolean[] remain = new boolean[dims.length];

                    for(int i = 0; i < remain.length; i++)
                        remain[i] = (mask >> i & 1) == 1;

                    sub("the grid " + Arrays.toString(dims) + " with periods " + Arrays.toString(periods) + " keeping " + Arrays.toString(remain), cart, dims, periods, remain);
                }

                Members.rejects("a pattern with fewer dimensions", () -> cart.Sub(new boolean[dims.length - 1]));
            }

        Check.done();
        MPI.Finalize();
    }

    private static void sub(String what, Cartcomm cart, int[] dims, boolean[] periods, boolean[] remain) throws Exception
    {
        int me = cart.Rank();
        int[] coords = Grid.coords(me, dims);

        // The processes that are in the same row, plane... of the dimensions that are dropped, in the order of their ranks
        List<Integer> members = new ArrayList<>();

        for(int rank = 0; rank < Grid.product(dims); rank++)
        {
            int[] other = Grid.coords(rank, dims);
            boolean same = true;

            for(int i = 0; i < dims.length; i++)
                same &= remain[i] || other[i] == coords[i];

            if(same)
                members.add(rank);
        }

        Cartcomm sub = cart.Sub(remain);
        int[] expected = members.stream().mapToInt(Integer::intValue).toArray();

        Comms.check(what, sub, expected);

        // Neither mpiJava nor MPI-1.3 say what the grid of a communicator with no dimension is: as in FastMPJ 1.0 and MPJ Express, it is a grid of one dimension with
        // one process, which has no neighbours because it is not periodic
        if(!contains(remain))
        {
            CartParms single = sub.Get();

            Check.equal(MPI.CART, sub.Topo_test(), what + ": Topo_test of the communicator with no dimension");
            Check.equal(new int[] {1}, single.dims, what + ": the dimensions of the communicator with no dimension");
            Check.equal(new int[] {0}, single.coords, what + ": the coordinates of the communicator with no dimension");
            Check.equal(new boolean[] {false}, single.periods, what + ": the periods of the communicator with no dimension");
            Check.equal(new int[] {0}, sub.Coords(0), what + ": Coords of the process of the communicator with no dimension");
            Check.equal(0, sub.Rank(new int[] {0}), what + ": Rank of the coordinates of the communicator with no dimension");
            Check.equal(MPI.PROC_NULL, sub.Shift(0, 1).rankDest, what + ": the destination of a shift in the communicator with no dimension");
            Check.equal(MPI.PROC_NULL, sub.Shift(0, 1).rankSource, what + ": the source of a shift in the communicator with no dimension");
            return;
        }

        List<Integer> keptDims = new ArrayList<>(), keptCoords = new ArrayList<>();
        List<Boolean> keptPeriods = new ArrayList<>();

        for(int i = 0; i < dims.length; i++)
            if(remain[i])
            {
                keptDims.add(dims[i]);
                keptCoords.add(coords[i]);
                keptPeriods.add(periods[i]);
            }

        CartParms parms = sub.Get();

        Check.equal(MPI.CART, sub.Topo_test(), what + ": Topo_test");
        Check.equal(keptDims.stream().mapToInt(Integer::intValue).toArray(), parms.dims, what + ": the dimensions");
        Check.equal(keptCoords.stream().mapToInt(Integer::intValue).toArray(), parms.coords, what + ": the coordinates");

        boolean[] expectedPeriods = new boolean[keptPeriods.size()];

        for(int i = 0; i < expectedPeriods.length; i++)
            expectedPeriods[i] = keptPeriods.get(i);

        Check.equal(expectedPeriods, parms.periods, what + ": the periods");
    }

    private static boolean contains(boolean[] remain)
    {
        for(boolean r : remain)
            if(r)
                return true;

        return false;
    }
}
