package es.udc.gac.fastmpj.it.mpi.topo;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Cartcomm;
import mpi.Graphcomm;
import mpi.MPI;

/**
 * {@code MPI_Cart_map} and {@code MPI_Graph_map} (MPI-1.3 6.5.7; mpiJava 1.2 {@code Cartcomm.Map}, {@code Graphcomm.Map}): the process gets the rank that it would have
 * in a grid or a graph that is not larger than the communicator, or {@code MPI_UNDEFINED} if it is not in it; the ranks that are given are all those
 * of the grid or the graph, one for each process that is in it, whatever the placement.
 */
@MpiProgram(np = {1, 4, 6, 8})
public class TopoMap
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        Cartcomm cart = MPI.COMM_WORLD.Create_cart(new int[] {n}, new boolean[] {false}, false);
        Graphcomm graph = MPI.COMM_WORLD.Create_graph(Graphs.build(Graphs.CHAIN, n)[0], Graphs.build(Graphs.CHAIN, n)[1], false);

        for(int places = 1; places <= n; places++)
        {
            final int p = places;

            for(int[] dims : Grid.grids(places, 2))
                placement("Cartcomm.Map of the grid " + java.util.Arrays.toString(dims), cart.Map(dims, new boolean[dims.length]), places);

            int[][] shape = Graphs.build(Graphs.CHAIN, places);

            placement("Graphcomm.Map of a graph of " + places + " nodes", graph.Map(shape[0], shape[1]), places);
        }

        Members.rejects("Cartcomm.Map of a grid with more positions than processes", () -> cart.Map(new int[] {n + 1}, new boolean[1]));
        Members.rejects("Cartcomm.Map with a negative dimension", () -> cart.Map(new int[] {-1}, new boolean[1]));

        Check.done();
        MPI.Finalize();
    }

    /** The new ranks of the processes: one of {@code 0 .. places - 1} for each, and {@code MPI.UNDEFINED} for the rest. */
    private static void placement(String what, int newRank, int places) throws Exception
    {
        int n = MPI.COMM_WORLD.Size();
        int[] mine = {newRank}, all = new int[n];

        MPI.COMM_WORLD.Allgather(mine, 0, 1, MPI.INT, all, 0, 1, MPI.INT);

        boolean[] taken = new boolean[places];
        int outside = 0;

        for(int rank : all)
            if(rank == MPI.UNDEFINED)
                outside++;
            else
            {
                Check.that(rank >= 0 && rank < places, what + ": the rank " + rank + " is not one of the " + places + " of the grid");
                Check.that(!taken[rank], what + ": the rank " + rank + " is given twice");
                taken[rank] = true;
            }

        Check.equal(n - places, outside, what + ": the processes that are not in it");
    }
}
