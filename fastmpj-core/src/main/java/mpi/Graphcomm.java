package mpi;

import es.udc.gac.fastmpj.xxdev.Device;

/** An intracommunicator whose processes are the nodes of a graph (a virtual topology). */
public class Graphcomm extends Intracomm
{
    private GraphParms graphParms = null;

    /* The result of Create_graph for a process that is not in the graph: MPI.COMM_NULL, as an object that answers Is_null */
    Graphcomm()
    {
        super();
    }

    Graphcomm(int[] index, int[] edges, boolean reorder, Device device, Group group, int context)
    {
        super(device, new Group(group), context);
        this.graphParms = new GraphParms(index, edges);
    }

    @Override
    public Object clone() throws MPIException
    {
        checkComm("clone");
        return this.Create_graph(this.graphParms.getIndex(), this.graphParms.getEdges(), false);
    }

    /**
     * Returns graph topology information.
     * <p>
     * Java binding of the MPI operation {@code MPI_GRAPHDIMS_GET} and
     * {@code MPI_GRAPH_GET}.
     * <p>
     * The number of nodes and number of edges can be extracted
     * from the sizes of the {@code index} and {@code edges} fields
     * of the returned object.
     *
     * @return object defining node degress and edges of graph
     */
    public GraphParms Get() throws MPIException
    {
        checkComm("Get");
        return new GraphParms(this.graphParms.getIndex(), this.graphParms.getEdges());
    }

    /**
     * Provides adjacency information for general graph topology.
     * <p>
     * Java binding of the MPI operations {@code MPI_GRAPH_NEIGHBOURS_COUNT}
     * and {@code MPI_GRAPH_NEIGHBOURS}.
     * <p>
     * The number of neighbours can be extracted from the size of the result.
     *
     * @param rank rank of a process in the group of this communicator
     * @return array of ranks of neighbouring processes to one specified
     */
    public int[] Neighbours(int rank) throws MPIException
    {
        checkComm("Neighbours");
        if(rank < 0 || rank >= graphParms.getIndex().length)
            throw error(new MPIErrRank("Error in Graphcomm.Neighbours() method: rank <"+rank+"> is not in the range [0-"+(graphParms.getIndex().length-1)+"]."));

        int nneighbours = graphParms.getIndex()[rank];
        int i = 0;
        int p = 0;

        if (rank > 0)
        {
            i = graphParms.index[rank - 1];
            nneighbours -= i;
            p = i;
        }

        int[] neighbours = new int[nneighbours];

        for (i = 0; i < nneighbours; ++i, ++p)
            neighbours[i] = graphParms.edges[p];

        return neighbours;
    }

    /**
     * Compute an optimal placement.
     * <p>
     * Java binding of the MPI operation {@code MPI_GRAPH_MAP}.
     * <p>
     * The number of nodes is taken to be size of the {@code index} argument.
     *
     * @param index node degrees
     * @param edges graph edges
     * @return reordered rank of calling process
     */
    public int Map(int[] index, int[] edges) throws MPIException
    {
        checkComm("Map");
        if(index == null)
            throw error(new MPIErrArg("Error in Graphcomm.Map() method: index array is null."));

        if(edges == null)
            throw error(new MPIErrArg("Error in Graphcomm.Map() method: edges array is null."));

        int rank = this.Group().Rank();

        return ( (rank < 0) || (rank >= index.length)) ? MPI.UNDEFINED : rank;
    }

    @Override
    public int Topo_test() throws MPIException
    {
        checkComm("Topo_test");
        return MPI.GRAPH;
    }
}
