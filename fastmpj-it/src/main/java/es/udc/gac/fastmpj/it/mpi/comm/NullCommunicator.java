package es.udc.gac.fastmpj.it.mpi.comm;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Cartcomm;
import mpi.Comm;
import mpi.Graphcomm;
import mpi.Intercomm;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIErrComm;
import mpi.MPIException;

/**
 * A null communicator in a call (MPI-1.3 7.3: {@code MPI_ERR_COMM}, "invalid communicator"; mpiJava 1.2 7.3: {@code MPIErrComm}). Every operation of
 * a communicator throws {@code MPIErrComm}, before it does anything, if the communicator is {@code MPI.COMM_NULL}, if it has been freed (a communicator that is freed is
 * {@code MPI.COMM_NULL}, MPI-1.3 5.4.3), or if it is the null communicator that a process gets when it is not in the grid or the graph that it asked for: the point-to-point
 * operations of every mode, probes, persistent requests, {@code Pack}, {@code Unpack}, {@code clone}, {@code Free} (a communicator cannot be freed twice), the error handler, the
 * collective operations, the constructors of communicators and the inquiries ({@code Size}, {@code Rank}, {@code Group}, {@code Topo_test}...), also the ones of the topologies and
 * of the inter-communicators. The peer communicator of {@code Create_intercomm} is only used by the leader of the local group (MPI-1.3 5.6.2), so only there is a null one an error ({@code IntercommCreate} has the
 * other processes give it). {@code Is_null} is the exception: it answers. So are the name of a communicator (MPI-2, the null communicator has one) and {@code Abort}. The
 * predefined communicators {@code COMM_WORLD} and {@code COMM_SELF} cannot be freed, and a null reference is as wrong as the null communicator in {@code Comm.Compare}. What
 * works is not changed by any of that: the other communicators go on working.
 */
@MpiProgram(np = {2}, timeoutSeconds = 60)
public class NullCommunicator
{
    private interface Operation
    {
        void run() throws Exception;
    }

    private static final List<String> failures = new ArrayList<>();

    /** The exception is {@code MPIErrComm} and its message names the operation that was called, not one that it calls inside */
    private static void rejects(String what, String method, Operation operation)
    {
        try
        {
            operation.run();
        }
        catch(MPIErrComm e)
        {
            if(e.getMessage() == null || !e.getMessage().startsWith("Error in " + method + "()") && !e.getMessage().contains("Comm." + method + "()"))
                failures.add(what + ": the message does not name " + method + " (" + e.getMessage() + ")");

            return;
        }
        catch(MPIException e)
        {
            failures.add(what + ": expected MPIErrComm and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }
        catch(Throwable e)
        {
            failures.add(what + ": expected MPIErrComm and got " + e);
            return;
        }

        failures.add(what + ": no exception was thrown");
    }

    /** Every operation of {@code Comm}, with arguments that are good in everything but the communicator */
    private static void communicator(String name, Comm c)
    {
        int[] buf = new int[4];
        byte[] packed = new byte[64];
        int[] counts = {1, 1};
        int[] displs = {0, 1};

        Check.that(c.Is_null(), name + ": is not null");

        rejects(name + ".Size", "Size", c::Size);
        rejects(name + ".Rank", "Rank", c::Rank);
        rejects(name + ".Group", "Group", c::Group);
        rejects(name + ".Test_inter", "Test_inter", c::Test_inter);
        rejects(name + ".Topo_test", "Topo_test", c::Topo_test);
        rejects(name + ".clone", "clone", c::clone);
        rejects(name + ".Free", "Free", c::Free);
        rejects(name + ".Errorhandler_get", "Errorhandler_get", c::Errorhandler_get);
        rejects(name + ".Errorhandler_set", "Errorhandler_set", () -> c.Errorhandler_set(MPI.ERRORS_RETURN));
        rejects(name + ".Attr_get", "Attr_get", () -> c.Attr_get(MPI.TAG_UB));

        rejects(name + ".Send", "Send", () -> c.Send(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Ssend", "Ssend", () -> c.Ssend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Rsend", "Rsend", () -> c.Rsend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Bsend", "Bsend", () -> c.Bsend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Isend", "Isend", () -> c.Isend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Issend", "Issend", () -> c.Issend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Irsend", "Irsend", () -> c.Irsend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Ibsend", "Ibsend", () -> c.Ibsend(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Recv", "Recv", () -> c.Recv(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Irecv", "Irecv", () -> c.Irecv(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Probe", "Probe", () -> c.Probe(0, 1));
        rejects(name + ".Iprobe", "Iprobe", () -> c.Iprobe(0, 1));
        rejects(name + ".Send_init", "Send_init", () -> c.Send_init(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Ssend_init", "Ssend_init", () -> c.Ssend_init(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Rsend_init", "Rsend_init", () -> c.Rsend_init(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Bsend_init", "Bsend_init", () -> c.Bsend_init(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Recv_init", "Recv_init", () -> c.Recv_init(buf, 0, 1, MPI.INT, 0, 1));
        rejects(name + ".Sendrecv", "Sendrecv", () -> c.Sendrecv(buf, 0, 1, MPI.INT, 0, 1, buf, 0, 1, MPI.INT, 0, 2));
        rejects(name + ".Sendrecv_replace", "Sendrecv_replace", () -> c.Sendrecv_replace(buf, 0, 1, MPI.INT, 0, 1, 0, 2));

        rejects(name + ".Pack", "Pack", () -> c.Pack(buf, 0, 1, MPI.INT, packed, 0));
        rejects(name + ".Unpack", "Unpack", () -> c.Unpack(packed, 0, buf, 0, 1, MPI.INT));
        rejects(name + ".Pack_size(int, Datatype)", "Pack_size", () -> c.Pack_size(1, MPI.INT));
        rejects(name + ".Pack_size(int, Object[])", "Pack_size", () -> c.Pack_size(1, new Object[] {"a"}));
        rejects(name + ".Create_intercomm", "Create_intercomm", () -> c.Create_intercomm(MPI.COMM_SELF, 0, 0, 1));

        if(!(c instanceof Intracomm))
            return;

        Intracomm intra = (Intracomm) c;

        rejects(name + ".Create", "Create", () -> intra.Create(MPI.COMM_WORLD.Group()));
        rejects(name + ".Split", "Split", () -> intra.Split(0, 0));
        rejects(name + ".Create_cart", "Create_cart", () -> intra.Create_cart(new int[] {1}, new boolean[] {false}, false));
        rejects(name + ".Create_graph", "Create_graph", () -> intra.Create_graph(new int[] {0}, new int[0], false));
        rejects(name + ".Barrier", "Barrier", intra::Barrier);
        rejects(name + ".Bcast", "Bcast", () -> intra.Bcast(buf, 0, 1, MPI.INT, 0));
        rejects(name + ".Gather", "Gather", () -> intra.Gather(buf, 0, 1, MPI.INT, new int[8], 0, 1, MPI.INT, 0));
        rejects(name + ".Gatherv", "Gatherv", () -> intra.Gatherv(buf, 0, 1, MPI.INT, new int[8], 0, counts, displs, MPI.INT, 0));
        rejects(name + ".Scatter", "Scatter", () -> intra.Scatter(new int[8], 0, 1, MPI.INT, buf, 0, 1, MPI.INT, 0));
        rejects(name + ".Scatterv", "Scatterv", () -> intra.Scatterv(new int[8], 0, counts, displs, MPI.INT, buf, 0, 1, MPI.INT, 0));
        rejects(name + ".Allgather", "Allgather", () -> intra.Allgather(buf, 0, 1, MPI.INT, new int[8], 0, 1, MPI.INT));
        rejects(name + ".Allgatherv", "Allgatherv", () -> intra.Allgatherv(buf, 0, 1, MPI.INT, new int[8], 0, counts, displs, MPI.INT));
        rejects(name + ".Alltoall", "Alltoall", () -> intra.Alltoall(new int[8], 0, 1, MPI.INT, new int[8], 0, 1, MPI.INT));
        rejects(name + ".Alltoallv", "Alltoallv", () -> intra.Alltoallv(new int[8], 0, counts, displs, MPI.INT, new int[8], 0, counts, displs, MPI.INT));
        rejects(name + ".Reduce", "Reduce", () -> intra.Reduce(buf, 0, new int[4], 0, 1, MPI.INT, MPI.SUM, 0));
        rejects(name + ".Allreduce", "Allreduce", () -> intra.Allreduce(buf, 0, new int[4], 0, 1, MPI.INT, MPI.SUM));
        rejects(name + ".Reduce_scatter", "Reduce_scatter", () -> intra.Reduce_scatter(new int[8], 0, buf, 0, counts, MPI.INT, MPI.SUM));
        rejects(name + ".Scan", "Scan", () -> intra.Scan(buf, 0, new int[4], 0, 1, MPI.INT, MPI.SUM));
    }

    private static void cartesian(String name, Cartcomm c)
    {
        rejects(name + ".Get", "Get", c::Get);
        rejects(name + ".Rank(int[])", "Rank", () -> c.Rank(new int[] {0}));
        rejects(name + ".Coords", "Coords", () -> c.Coords(0));
        rejects(name + ".Shift", "Shift", () -> c.Shift(0, 1));
        rejects(name + ".Sub", "Sub", () -> c.Sub(new boolean[] {true}));
        rejects(name + ".Map", "Map", () -> c.Map(new int[] {1}, new boolean[] {false}));
    }

    private static void graph(String name, Graphcomm c)
    {
        rejects(name + ".Get", "Get", c::Get);
        rejects(name + ".Neighbours", "Neighbours", () -> c.Neighbours(0));
        rejects(name + ".Map", "Map", () -> c.Map(new int[] {0}, new int[0]));
    }

    private static void inter(String name, Intercomm c)
    {
        rejects(name + ".Remote_size", "Remote_size", c::Remote_size);
        rejects(name + ".Remote_group", "Remote_group", c::Remote_group);
        rejects(name + ".Merge", "Merge", () -> c.Merge(false));
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank();

        MPI.Buffer_attach(new byte[4096]);

        Intracomm freed = (Intracomm) MPI.COMM_WORLD.clone();
        Cartcomm freedCart = MPI.COMM_WORLD.Create_cart(new int[] {2}, new boolean[] {false}, false);
        Graphcomm freedGraph = MPI.COMM_WORLD.Create_graph(new int[] {1, 2}, new int[] {1, 0}, false);
        Intracomm alone = MPI.COMM_WORLD.Split(rank, 0);
        Intercomm freedInter = MPI.COMM_WORLD.Create_intercomm(alone, 0, 1 - rank, 7);

        // Rank 1 is not in a grid of one process: it gets the null communicator of the topology
        Cartcomm leftOut = MPI.COMM_WORLD.Create_cart(new int[] {1}, new boolean[] {false}, false);

        freed.Free();
        freedCart.Free();
        freedGraph.Free();
        freedInter.Free();
        alone.Free();

        communicator("COMM_NULL", MPI.COMM_NULL);
        communicator("a communicator that has been freed", freed);
        communicator("a Cartcomm that has been freed", freedCart);
        cartesian("a Cartcomm that has been freed", freedCart);
        communicator("a Graphcomm that has been freed", freedGraph);
        graph("a Graphcomm that has been freed", freedGraph);
        communicator("an Intercomm that has been freed", freedInter);
        inter("an Intercomm that has been freed", freedInter);

        if(rank == 1)
        {
            Check.that(leftOut.Is_null(), "a process that is not in the grid has a communicator that is not null");
            communicator("the Cartcomm of a process that is not in the grid", leftOut);
            cartesian("the Cartcomm of a process that is not in the grid", leftOut);
        }
        else
            Check.that(!leftOut.Is_null(), "a process that is in the grid has a null communicator");

        // Comm.Compare, and the predefined communicators
        rejects("Compare of the null communicator with COMM_WORLD", "Compare", () -> Comm.Compare(MPI.COMM_NULL, MPI.COMM_WORLD));
        rejects("Compare of COMM_WORLD with the null communicator", "Compare", () -> Comm.Compare(MPI.COMM_WORLD, MPI.COMM_NULL));
        rejects("Compare of the null communicator with itself", "Compare", () -> Comm.Compare(MPI.COMM_NULL, MPI.COMM_NULL));
        rejects("Compare of a communicator that has been freed with COMM_WORLD", "Compare", () -> Comm.Compare(freed, MPI.COMM_WORLD));
        rejects("Compare of a null reference with COMM_WORLD", "Compare", () -> Comm.Compare(null, MPI.COMM_WORLD));
        rejects("Compare of COMM_WORLD with a null reference", "Compare", () -> Comm.Compare(MPI.COMM_WORLD, null));
        rejects("Free of COMM_WORLD", "Free", MPI.COMM_WORLD::Free);
        rejects("Free of COMM_SELF", "Free", MPI.COMM_SELF::Free);

        // The name and Is_null are for any communicator, the null one included
        Check.equal("MPI.COMM_NULL", MPI.COMM_NULL.Get_name(), "the name of COMM_NULL");
        Check.that(MPI.COMM_NULL.Is_null() && freed.Is_null(), "Is_null does not answer for a null communicator");

        // None of that touched what is alive
        Check.equal(2, MPI.COMM_WORLD.Size(), "the size of COMM_WORLD after the errors");
        Check.equal(1, MPI.COMM_SELF.Size(), "the size of COMM_SELF after the errors");

        int[] sum = new int[1];

        MPI.COMM_WORLD.Allreduce(new int[] {rank + 1}, 0, sum, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(3, sum[0], "an Allreduce of COMM_WORLD after the errors");

        MPI.Buffer_detach();

        if(!failures.isEmpty())
            Check.fail(failures.size() + " operations did not throw MPIErrComm:\n  " + String.join("\n  ", failures));

        Check.done();
        MPI.Finalize();
    }
}
