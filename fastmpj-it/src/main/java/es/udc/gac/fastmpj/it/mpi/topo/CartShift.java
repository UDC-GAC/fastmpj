package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Cartcomm;
import mpi.MPI;
import mpi.ShiftParms;

/**
 * {@code MPI_Cart_shift} (MPI-1.3 6.5.5; mpiJava 1.2 {@code Cartcomm.Shift}): the destination is the process that is {@code disp} positions on in the
 * direction and the source the one that is {@code disp} positions back, so that a {@code Sendrecv} with them moves the data on; in a periodic dimension the
 * ends are joined, and in one that is not the one that is out of range is {@code MPI_PROC_NULL}, which the {@code Sendrecv}
 * takes as a process that does not send or receive. Each shift is also made, and what arrives is checked.
 */
@MpiProgram(np = {1, 4, 6, 8})
public class CartShift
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

                for(int direction = 0; direction < dims.length; direction++)
                    for(int disp = -4; disp <= 4; disp++)
                        shift(what, cart, dims, periods, direction, disp);

                final int ndims = dims.length;

                Members.rejects(what + ": a direction that is the number of dimensions", () -> cart.Shift(ndims, 1));
                Members.rejects(what + ": a negative direction", () -> cart.Shift(-1, 1));
            }

        Check.done();
        MPI.Finalize();
    }

    private static void shift(String what, Cartcomm cart, int[] dims, boolean[] periods, int direction, int disp) throws Exception
    {
        int me = cart.Rank();
        int[] coords = Grid.coords(me, dims);
        String shift = what + ", direction " + direction + ", displacement " + disp;

        ShiftParms parms = cart.Shift(direction, disp);

        Check.equal(neighbour(coords, dims, periods, direction, disp), parms.rankDest, shift + ": the destination");
        Check.equal(neighbour(coords, dims, periods, direction, -disp), parms.rankSource, shift + ": the source");

        // The data moves on: what is received is the rank of the source, and nothing if there is none
        int[] sent = {me}, received = {-7};

        cart.Sendrecv(sent, 0, 1, MPI.INT, parms.rankDest, 11, received, 0, 1, MPI.INT, parms.rankSource, 11);
        Check.equal(parms.rankSource == MPI.PROC_NULL ? -7 : parms.rankSource, received[0], shift + ": what a Sendrecv with the source and the destination received");
    }

    /** The rank of the process {@code disp} positions on in the direction, or {@code MPI.PROC_NULL}. */
    private static int neighbour(int[] coords, int[] dims, boolean[] periods, int direction, int disp)
    {
        int[] moved = coords.clone();

        moved[direction] += disp;

        if(moved[direction] < 0 || moved[direction] >= dims[direction])
        {
            if(!periods[direction])
                return MPI.PROC_NULL;

            moved[direction] = Math.floorMod(moved[direction], dims[direction]);
        }

        return Grid.rank(moved, dims);
    }
}
