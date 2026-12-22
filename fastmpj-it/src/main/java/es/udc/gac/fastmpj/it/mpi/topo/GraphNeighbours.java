package es.udc.gac.fastmpj.it.mpi.topo;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Graphcomm;
import mpi.MPI;

/**
 * {@code MPI_Graph_neighbors_count} and {@code MPI_Graph_neighbors} (MPI-1.3 6.5.4; mpiJava 1.2 {@code Graphcomm.Neighbours}, where the count is the length of the array):
 * the neighbours of each node in the order that they were listed, also for a node that has none; a node that the graph does not have is an error.
 * With eight processes the shuffle-exchange graph of example 6.3 of the standard is made and the three permutations of its code are run.
 */
@MpiProgram(np = {1, 4, 6, 8})
public class GraphNeighbours
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        for(int kind = 0; kind < Graphs.KINDS; kind++)
        {
            int[][] shape = Graphs.build(kind, n);
            Graphcomm graph = MPI.COMM_WORLD.Create_graph(shape[0], shape[1], false);

            for(int node = 0; node < n; node++)
                Check.equal(Graphs.neighbours(kind, n, node), graph.Neighbours(node), "the neighbours of the node " + node + " in " + Graphs.name(kind));

            final int nodes = n;

            Members.rejects("the neighbours of a node that is the number of nodes", () -> graph.Neighbours(nodes));
            Members.rejects("the neighbours of a negative node", () -> graph.Neighbours(-1));
        }

        if(n == 8)
            shuffleExchange();

        Check.done();
        MPI.Finalize();
    }

    /** Example 6.3: each process has three neighbours, in this order: exchange, shuffle and unshuffle. */
    private static void shuffleExchange() throws Exception
    {
        int[][] lists = new int[8][];

        for(int a = 0; a < 8; a++)
            lists[a] = new int[] {a ^ 1, (a << 1 | a >> 2) & 7, a >> 1 | (a & 1) << 2};

        // The table of the standard
        Check.equal(new int[] {1, 0, 0}, lists[0], "the neighbours of 000 in the table of the example");
        Check.equal(new int[] {0, 2, 4}, lists[1], "the neighbours of 001 in the table of the example");
        Check.equal(new int[] {6, 7, 7}, lists[7], "the neighbours of 111 in the table of the example");

        int[][] shape = Graphs.fromLists(lists);
        Graphcomm graph = MPI.COMM_WORLD.Create_graph(shape[0], shape[1], false);
        int me = graph.Rank();
        int[] neighbours = graph.Neighbours(me);

        Check.equal(lists[me], neighbours, "the neighbours that the process gets");

        // The code of the example: the permutations, each one with Sendrecv_replace, against the same permutations on a table
        int[] a = {me};

        graph.Sendrecv_replace(a, 0, 1, MPI.INT, neighbours[0], 0, neighbours[0], 0);
        graph.Sendrecv_replace(a, 0, 1, MPI.INT, neighbours[1], 0, neighbours[2], 0);
        graph.Sendrecv_replace(a, 0, 1, MPI.INT, neighbours[2], 0, neighbours[1], 0);

        int[] value = new int[8], next = new int[8];

        for(int i = 0; i < 8; i++)
            value[i] = i;

        for(int i = 0; i < 8; i++)
            next[i] = value[lists[i][0]];

        System.arraycopy(next, 0, value, 0, 8);

        for(int i = 0; i < 8; i++)
            next[lists[i][1]] = value[i];

        System.arraycopy(next, 0, value, 0, 8);

        for(int i = 0; i < 8; i++)
            next[lists[i][2]] = value[i];

        Check.equal(next[me], a[0], "the value after the three permutations of the example");

    }
}
