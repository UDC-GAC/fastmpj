package mpi;

/** The description of a graph topology, as {@link Graphcomm#Get()} returns it. */
public class GraphParms
{
    /** Cumulative number of edges: {@code index[i]} is the total degree of nodes 0 to {@code i}. */
    public int[] index;
    /** The lists of neighbours of all the nodes, one after the other. */
    public int[] edges;

    GraphParms(int[] index, int[] edges)
    {
        this.index = new int[index.length];
        this.edges = new int[edges.length];
        System.arraycopy(index, 0, this.index, 0, index.length);
        System.arraycopy(edges, 0, this.edges, 0, edges.length);
    }

    int[] getIndex() {
        return index;
    }

    int[] getEdges() {
        return edges;
    }
}
