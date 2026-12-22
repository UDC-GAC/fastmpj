package es.udc.gac.fastmpj.it.mpi.topo;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.comm.Comms;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Comm;
import mpi.GraphParms;
import mpi.Graphcomm;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Graph_create}, {@code MPI_Graph_get} and {@code MPI_Topo_test} (MPI-1.3 6.5.3 and 6.5.4; mpiJava 1.2 {@code Intracomm.Create_graph},
 * {@code Graphcomm.Get}): the new communicator has the graph that was given, as it was given (example 6.2 of the standard is made as it is), and with
 * {@code reorder} false each process has the rank that it had; if the graph has fewer nodes than the communicator has processes the others get
 * {@code MPI_COMM_NULL}, and a graph that has more is an error. The topology of a duplicate is the same, and a communicator made from one with
 * {@code Create} or {@code Split} has none.
 */
@MpiProgram(np = {1, 4, 6, 8})
public class GraphCreate
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();

        for(int kind = 0; kind < Graphs.KINDS; kind++)
            for(boolean reorder : new boolean[] {false, true})
            {
                graph(Graphs.name(kind), kind, n, reorder);

                if(n > 1)
                    graph(Graphs.name(kind) + " with a process left out", kind, n - 1, reorder);
            }

        // Example 6.2 of the standard
        if(n == 4)
        {
            Graphcomm graph = MPI.COMM_WORLD.Create_graph(new int[] {2, 3, 4, 6}, new int[] {1, 3, 0, 3, 0, 2}, false);
            GraphParms parms = graph.Get();

            Check.equal(new int[] {2, 3, 4, 6}, parms.index, "the index of the example 6.2");
            Check.equal(new int[] {1, 3, 0, 3, 0, 2}, parms.edges, "the edges of the example 6.2");
        }

        Graphcomm graph = MPI.COMM_WORLD.Create_graph(Graphs.build(Graphs.CHAIN, n)[0], Graphs.build(Graphs.CHAIN, n)[1], false);

        copies(graph, n);
        errors(n);

        Check.done();
        MPI.Finalize();
    }

    private static void graph(String what, int kind, int nodes, boolean reorder) throws Exception
    {
        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();
        int[][] shape = Graphs.build(kind, nodes);
        String text = what + " of " + nodes + " nodes with reorder " + reorder;

        Graphcomm graph = MPI.COMM_WORLD.Create_graph(shape[0], shape[1], reorder);

        Check.that(graph != null, text + ": a process that is not in the graph got a null reference, not MPI.COMM_NULL");

        int[] out = {graph.Is_null() ? 1 : 0}, left = new int[1];

        MPI.COMM_WORLD.Allreduce(out, 0, left, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(n - nodes, left[0], text + ": the number of processes that are left out");

        if(!reorder)
            Check.equal(me >= nodes, graph.Is_null(), text + ": the processes that are left out when the ranks are not reordered");

        if(graph.Is_null())
            return;

        Check.equal(MPI.GRAPH, graph.Topo_test(), text + ": Topo_test");
        Check.that(!graph.Test_inter(), text + ": it is an inter-communicator");
        Check.equal(nodes, graph.Size(), text + ": Size");

        if(!reorder)
            Check.equal(me, graph.Rank(), text + ": the rank is not the one that the process had");

        GraphParms parms = graph.Get();

        Check.equal(shape[0], parms.index, text + ": the index of Get");
        Check.equal(shape[1], parms.edges, text + ": the edges of Get");

        int[] mine = {me}, all = new int[nodes];

        graph.Allgather(mine, 0, 1, MPI.INT, all, 0, 1, MPI.INT);
        Check.equal(nodes, (int) Arrays.stream(all).distinct().count(), text + ": the processes of the graph are repeated");

        if(!reorder)
            Check.equal(Members.all(nodes), all, text + ": the processes of the graph, in order");

        Check.equal(me, all[graph.Rank()], text + ": the position of this process in the graph");
    }

    private static void copies(Graphcomm graph, int n) throws Exception
    {
        Comm dup = (Comm) graph.clone();

        Check.that(dup instanceof Graphcomm, "a duplicate of a graph communicator is a " + dup.getClass().getName());
        Check.equal(MPI.GRAPH, dup.Topo_test(), "Topo_test of a duplicate");

        GraphParms before = graph.Get(), after = ((Graphcomm) dup).Get();

        Check.equal(before.index, after.index, "the index of a duplicate");
        Check.equal(before.edges, after.edges, "the edges of a duplicate");
        Comms.check("a duplicate of a graph communicator", dup, Members.all(n));

        Intracomm made = graph.Create(graph.Group());

        Check.equal(MPI.UNDEFINED, made.Topo_test(), "Topo_test of a communicator made with Create from a graph one");
        Check.equal(MPI.UNDEFINED, graph.Split(0, 0).Topo_test(), "Topo_test of a communicator made with Split from a graph one");

        // What Get returns is a copy: changing it does not change the topology
        GraphParms parms = graph.Get();

        Arrays.fill(parms.index, 99);
        Arrays.fill(parms.edges, 99);
        Check.equal(Graphs.build(Graphs.CHAIN, n)[0], graph.Get().index, "the index after the caller changed the one that Get returned");
        Check.equal(Graphs.build(Graphs.CHAIN, n)[1], graph.Get().edges, "the edges after the caller changed the ones that Get returned");
    }

    private static void errors(int n) throws Exception
    {
        int[][] shape = Graphs.build(Graphs.CHAIN, n + 1);

        Members.rejects("a graph with more nodes than processes", () -> MPI.COMM_WORLD.Create_graph(shape[0], shape[1], false));

        int[][] fine = Graphs.build(Graphs.CHAIN, n);

        Members.rejects("a list of edges that is not as long as the last entry of the index", () -> MPI.COMM_WORLD.Create_graph(fine[0], Arrays.copyOf(fine[1], fine[1].length + 1), false));
    }
}
