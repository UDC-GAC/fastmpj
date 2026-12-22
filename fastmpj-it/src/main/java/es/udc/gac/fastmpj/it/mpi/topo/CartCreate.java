package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.comm.Comms;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.CartParms;
import mpi.Cartcomm;
import mpi.Comm;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Cart_create}, {@code MPI_Cart_get}, {@code MPI_Topo_test} (MPI-1.3 6.5.1 and 6.5.4; mpiJava 1.2 {@code Intracomm.Create_cart},
 * {@code Cartcomm.Get}): the new communicator has the grid of every shape, periodic or not, and with {@code reorder} false each process has
 * the rank that it had; if the grid has fewer positions than the communicator has processes the others get {@code MPI_COMM_NULL}, and
 * a grid that has more is an error. The topology of a duplicate of the communicator is the same (MPI-1.3 5.4.2), and the communicators that are made from
 * one with {@code Create} or {@code Split} have none, nor have the inter-communicators (5.6 and 6.1).
 */
@MpiProgram(np = {1, 4, 6, 8})
public class CartCreate
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        Check.equal(MPI.UNDEFINED, MPI.COMM_WORLD.Topo_test(), "Topo_test of COMM_WORLD");
        Check.equal(MPI.UNDEFINED, MPI.COMM_SELF.Topo_test(), "Topo_test of COMM_SELF");

        for(int[] dims : Grid.grids(n, 3))
            for(int pattern = 0; pattern < 3; pattern++)
                for(boolean reorder : new boolean[] {false, true})
                    cart(MPI.COMM_WORLD, dims, Grid.periods(pattern, dims.length), reorder, n);

        // A grid smaller than the communicator: the processes that are left out get MPI.COMM_NULL
        if(n > 1)
            for(int[] dims : Grid.grids(n - 1, 2))
                for(boolean reorder : new boolean[] {false, true})
                    cart(MPI.COMM_WORLD, dims, Grid.periods(2, dims.length), reorder, n - 1);

        int[] dims = {n};
        Cartcomm cart = MPI.COMM_WORLD.Create_cart(dims, new boolean[] {true}, false);

        copies(cart, n);
        errors(n);

        Check.done();
        MPI.Finalize();
    }

    /** A grid of {@code places} positions made from {@code comm}, and what the processes find in it. */
    private static void cart(Intracomm comm, int[] dims, boolean[] periods, boolean reorder, int places) throws Exception
    {
        int n = comm.Size();
        int me = comm.Rank();
        String what = "the grid " + Arrays.toString(dims) + " with periods " + Arrays.toString(periods) + " and reorder " + reorder;

        Cartcomm cart = comm.Create_cart(dims, periods, reorder);

        Check.that(cart != null, what + ": a process that is not in the grid got a null reference, not MPI.COMM_NULL");

        int[] out = {cart.Is_null() ? 1 : 0}, left = new int[1];

        comm.Allreduce(out, 0, left, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(n - places, left[0], what + ": the number of processes that are left out");

        if(!reorder)
            Check.equal(me >= places, cart.Is_null(), what + ": the processes that are left out when the ranks are not reordered");

        if(cart.Is_null())
            return;

        Check.equal(MPI.CART, cart.Topo_test(), what + ": Topo_test");
        Check.that(!cart.Test_inter(), what + ": it is an inter-communicator");
        Check.equal(places, cart.Size(), what + ": Size");
        Check.that(cart.Rank() >= 0 && cart.Rank() < places, what + ": Rank " + cart.Rank());

        if(!reorder)
            Check.equal(me, cart.Rank(), what + ": the rank is not the one that the process had");

        CartParms parms = cart.Get();

        Check.equal(dims, parms.dims, what + ": the dimensions of Get");
        Check.equal(periods, parms.periods, what + ": the periods of Get");
        Check.equal(Grid.coords(cart.Rank(), dims), parms.coords, what + ": the coordinates of Get");

        // The processes of the communicator are the ones that it says, and it works
        int[] mine = {comm.Rank()}, all = new int[places];

        cart.Allgather(mine, 0, 1, MPI.INT, all, 0, 1, MPI.INT);

        Check.equal(places, (int) Arrays.stream(all).distinct().count(), what + ": the processes of the grid are repeated");

        if(!reorder)
            Check.equal(Members.all(places), all, what + ": the processes of the grid, in order");

        Check.equal(me, all[cart.Rank()], what + ": the position of this process in the grid");
    }

    /** The duplicate keeps the topology; a communicator made with Create or Split does not have it. */
    private static void copies(Cartcomm cart, int n) throws Exception
    {
        Comm dup = (Comm) cart.clone();

        Check.that(dup instanceof Cartcomm, "a duplicate of a Cartesian communicator is a " + dup.getClass().getName());
        Check.equal(MPI.CART, dup.Topo_test(), "Topo_test of a duplicate");

        CartParms before = cart.Get(), after = ((Cartcomm) dup).Get();

        Check.equal(before.dims, after.dims, "the dimensions of a duplicate");
        Check.equal(before.periods, after.periods, "the periods of a duplicate");
        Check.equal(before.coords, after.coords, "the coordinates of a duplicate");
        Comms.check("a duplicate of a Cartesian communicator", dup, Members.all(n));

        Check.equal(MPI.UNDEFINED, cart.Create(cart.Group()).Topo_test(), "Topo_test of a communicator made with Create from a Cartesian one");
        Check.equal(MPI.UNDEFINED, cart.Split(0, 0).Topo_test(), "Topo_test of a communicator made with Split from a Cartesian one");

        // What Get returns is a copy: changing it does not change the topology
        CartParms parms = cart.Get();

        Arrays.fill(parms.dims, 99);
        Arrays.fill(parms.coords, 99);
        Check.equal(Grid.coords(cart.Rank(), new int[] {n}), cart.Get().coords, "the coordinates after the caller changed those that Get returned");
        Check.equal(new int[] {n}, cart.Get().dims, "the dimensions after the caller changed those that Get returned");
    }

    private static void errors(int n) throws Exception
    {
        boolean[] one = {false};

        Members.rejects("a grid with more positions than processes", () -> MPI.COMM_WORLD.Create_cart(new int[] {n + 1}, one, false));
        Members.rejects("a grid with more positions than processes, in two dimensions", () -> MPI.COMM_WORLD.Create_cart(new int[] {n, 2}, new boolean[] {false, false}, false));
        Members.rejects("a negative dimension", () -> MPI.COMM_WORLD.Create_cart(new int[] {-1}, one, false));
        Members.rejects("periods and dimensions that do not have the same length", () -> MPI.COMM_WORLD.Create_cart(new int[] {n, 1}, one, false));
    }
}
