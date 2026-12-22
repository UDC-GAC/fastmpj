package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The graphs that the programs make, in the form that {@code Create_graph} takes ({@code index}, {@code edges}): MPI-1.3 6.5.3, example 6.2. */
final class Graphs
{
    static final int CHAIN = 0, STAR = 1, COMPLETE = 2, EMPTY = 3, KINDS = 4;

    private Graphs()
    {}

    /** The neighbours of each node, in the order that they are listed. */
    static int[] neighbours(int kind, int nodes, int node)
    {
        List<Integer> list = new ArrayList<>();

        switch(kind)
        {
            case CHAIN:
                if(node > 0)
                    list.add(node - 1);

                if(node < nodes - 1)
                    list.add(node + 1);

                break;

            case STAR:
                if(node == 0)
                    for(int i = 1; i < nodes; i++)
                        list.add(i);
                else
                    list.add(0);

                break;

            case COMPLETE:
                for(int i = nodes - 1; i >= 0; i--)
                    if(i != node)
                        list.add(i);

                break;

            default:
                break;
        }

        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    /** {@code {index, edges}} of a graph of {@code nodes} nodes. */
    static int[][] build(int kind, int nodes)
    {
        int[][] lists = new int[nodes][];

        for(int node = 0; node < nodes; node++)
            lists[node] = neighbours(kind, nodes, node);

        return fromLists(lists);
    }

    static int[][] fromLists(int[][] lists)
    {
        int[] index = new int[lists.length];
        int[] edges = new int[0];

        for(int node = 0; node < lists.length; node++)
        {
            edges = Arrays.copyOf(edges, edges.length + lists[node].length);
            System.arraycopy(lists[node], 0, edges, edges.length - lists[node].length, lists[node].length);
            index[node] = edges.length;
        }

        return new int[][] {index, edges};
    }

    static String name(int kind)
    {
        return new String[] {"a chain", "a star", "a complete graph", "a graph without edges"}[kind];
    }
}
