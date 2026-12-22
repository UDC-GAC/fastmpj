package es.udc.gac.fastmpj.it.mpi.env;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Cartcomm;
import mpi.Comm;
import mpi.Errhandler;
import mpi.Graphcomm;
import mpi.Intercomm;
import mpi.Intracomm;
import mpi.MPI;

/**
 * A new communicator has the error handler of the one that it is made from (MPI-1.3 7.2: it inherits it from the "parent"), and
 * from then on the two are independent. The parent has {@code ERRORS_ARE_FATAL}, which is not the default, so that an inherited
 * handler cannot be mistaken for a new one: {@code Dup}, {@code Create}, {@code Split}, {@code Create_cart}, {@code Create_graph},
 * {@code Cartcomm.Sub} and the duplicate of a topology, and, for an inter-communicator, {@code Create_intercomm} (which takes it
 * from the local intra-communicator and not from the peer), {@code Merge} and {@code Dup}.
 */
@MpiProgram(np = {4})
public class ErrhandlerInherited
{
    private static void is(Errhandler expected, Comm comm, String what) throws Exception
    {
        Check.that(comm.Errorhandler_get() == expected, what + ": it does not have the error handler of the communicator that it was made from");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        Check.processes(4);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_ARE_FATAL);

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();
        is(MPI.ERRORS_ARE_FATAL, dup, "Dup");

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_RETURN);
        is(MPI.ERRORS_ARE_FATAL, dup, "Dup, after the error handler of the parent was changed");
        dup.Errorhandler_set(MPI.ERRORS_RETURN);
        is(MPI.ERRORS_RETURN, MPI.COMM_WORLD, "the parent, after the error handler of the duplicate was changed");

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_ARE_FATAL);
        is(MPI.ERRORS_ARE_FATAL, MPI.COMM_WORLD.Create(MPI.COMM_WORLD.Group()), "Create");
        is(MPI.ERRORS_ARE_FATAL, MPI.COMM_WORLD.Split(me % 2, me), "Split");

        Cartcomm cart = MPI.COMM_WORLD.Create_cart(new int[] {n}, new boolean[] {true}, false);
        is(MPI.ERRORS_ARE_FATAL, cart, "Create_cart");
        is(MPI.ERRORS_ARE_FATAL, (Comm) cart.clone(), "Dup of a Cartcomm");
        is(MPI.ERRORS_ARE_FATAL, cart.Sub(new boolean[] {true}), "Cartcomm.Sub");

        // A chain of the four processes
        Graphcomm graph = MPI.COMM_WORLD.Create_graph(new int[] {1, 3, 5, 6}, new int[] {1, 0, 2, 1, 3, 2}, false);
        is(MPI.ERRORS_ARE_FATAL, graph, "Create_graph");
        is(MPI.ERRORS_ARE_FATAL, (Comm) graph.clone(), "Dup of a Graphcomm");

        // The peer is COMM_WORLD, which returns the errors, and the local communicator does not
        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_RETURN);

        boolean low = me < n / 2;
        Intracomm local = MPI.COMM_WORLD.Split(low ? 0 : 1, me);

        local.Errorhandler_set(MPI.ERRORS_ARE_FATAL);

        Intercomm inter = MPI.COMM_WORLD.Create_intercomm(local, 0, low ? n / 2 : 0, 99);
        is(MPI.ERRORS_ARE_FATAL, inter, "Create_intercomm (from the local communicator)");
        is(MPI.ERRORS_ARE_FATAL, inter.Merge(low), "Merge");
        is(MPI.ERRORS_ARE_FATAL, inter.clone(), "Dup of an Intercomm");

        MPI.COMM_WORLD.Errorhandler_set(MPI.ERRORS_RETURN);

        Check.done();
        MPI.Finalize();
    }
}
