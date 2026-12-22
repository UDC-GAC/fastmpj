package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIErrBuffer;
import mpi.MPIErrCount;
import mpi.MPIErrRank;
import mpi.MPIErrTag;
import mpi.MPIErrType;
import mpi.MPIException;
import mpi.Prequest;
import mpi.Status;

/**
 * The arguments of a persistent request are checked when it is created, as the arguments of the send or the receive that it stands for are (MPI-1.3 3.9: the call that creates it
 * is the one in error), and not when it is started: {@code Send_init}, {@code Bsend_init}, {@code Ssend_init}, {@code Rsend_init} and {@code Recv_init} throw an {@code MPIErrType} for a datatype that
 * is null or whose base type is not the one of the array, an {@code MPIErrBuffer} for a buffer that is null, is not an array or is too short, an {@code MPIErrCount} for a negative count, an
 * {@code MPIErrTag} for a tag that is out of range ({@code MPI.ANY_TAG} is one for a send and is good for a receive) and an {@code MPIErrRank} for a destination or a source that is not a rank
 * ({@code MPI.ANY_SOURCE} is good for a receive). {@code MPI.PROC_NULL} is a good peer, and the request that is created with it completes with an empty status.
 */
@MpiProgram(np = {2})
public class PersistentArguments
{
    private interface Make
    {
        Prequest run(Object buf, int offset, int count, Datatype type, int peer, int tag) throws Exception;
    }

    private static final String[] NAMES = {"Send_init", "Bsend_init", "Ssend_init", "Rsend_init", "Recv_init"};

    private static void expect(Class<? extends MPIException> expected, String what, Make make, Object buf, int offset, int count, Datatype type, int peer, int tag) throws Exception
    {
        try
        {
            make.run(buf, offset, count, type, peer, tag);
        }
        catch(MPIException e)
        {
            Check.that(e.getClass() == expected, what + ": expected " + expected.getSimpleName() + " and got " + e.getClass().getSimpleName() + " (" + e.getMessage() + ")");
            return;
        }

        Check.fail(what + ": no exception was thrown");
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank(), peer = 1 - rank;
        Make[] makes = {(b, o, c, t, p, g) -> MPI.COMM_WORLD.Send_init(b, o, c, t, p, g), (b, o, c, t, p, g) -> MPI.COMM_WORLD.Bsend_init(b, o, c, t, p, g),
                (b, o, c, t, p, g) -> MPI.COMM_WORLD.Ssend_init(b, o, c, t, p, g), (b, o, c, t, p, g) -> MPI.COMM_WORLD.Rsend_init(b, o, c, t, p, g),
                (b, o, c, t, p, g) -> MPI.COMM_WORLD.Recv_init(b, o, c, t, p, g)};

        for(int i = 0; i < makes.length; i++)
        {
            String name = NAMES[i];
            Make make = makes[i];
            boolean receive = i == makes.length - 1;

            expect(MPIErrType.class, name + " with a null datatype", make, new int[4], 0, 1, null, peer, 1);
            expect(MPIErrBuffer.class, name + " with a null buffer", make, null, 0, 1, MPI.INT, peer, 1);
            expect(MPIErrBuffer.class, name + " with a buffer that is not an array", make, "text", 0, 1, MPI.INT, peer, 1);
            expect(MPIErrType.class, name + " of a double[] as MPI.INT", make, new double[4], 0, 1, MPI.INT, peer, 1);
            expect(MPIErrCount.class, name + " with a negative count", make, new int[4], 0, -1, MPI.INT, peer, 1);
            expect(MPIErrBuffer.class, name + " with more items than the array has", make, new int[4], 0, 5, MPI.INT, peer, 1);
            expect(MPIErrBuffer.class, name + " with a negative offset", make, new int[4], -1, 1, MPI.INT, peer, 1);

            expect(MPIErrTag.class, name + " with a negative tag", make, new int[4], 0, 1, MPI.INT, peer, -1);
            expect(MPIErrTag.class, name + " with a tag above MPI.TAG_UB", make, new int[4], 0, 1, MPI.INT, peer, 32768);

            if(!receive)
                expect(MPIErrTag.class, name + " with MPI.ANY_TAG", make, new int[4], 0, 1, MPI.INT, peer, MPI.ANY_TAG);

            expect(MPIErrRank.class, name + " with a negative peer", make, new int[4], 0, 1, MPI.INT, -7, 1);
            expect(MPIErrRank.class, name + " with a peer that is not in the communicator", make, new int[4], 0, 1, MPI.INT, 2, 1);

            if(!receive)
                expect(MPIErrRank.class, name + " with MPI.ANY_SOURCE as the destination", make, new int[4], 0, 1, MPI.INT, MPI.ANY_SOURCE, 1);
        }

        // What is valid can be created: MPI.ANY_SOURCE and MPI.ANY_TAG for a receive, and MPI.PROC_NULL, which completes at once with an empty status
        Prequest any = MPI.COMM_WORLD.Recv_init(new int[1], 0, 1, MPI.INT, MPI.ANY_SOURCE, MPI.ANY_TAG);

        Check.that(!any.Is_null(), "a receive from MPI.ANY_SOURCE with MPI.ANY_TAG was not created");

        for(int i = 0; i < makes.length; i++)
        {
            Prequest nobody = makes[i].run(new int[1], 0, 1, MPI.INT, MPI.PROC_NULL, 1);

            nobody.Start();

            Status status = nobody.Wait();

            Check.that(status != null, NAMES[i] + " with MPI.PROC_NULL did not complete with a status");

            if(i == makes.length - 1)
                Check.equal(MPI.PROC_NULL, status.source, "source of the receive from MPI.PROC_NULL");
        }

        Check.done();
        MPI.Finalize();
    }
}
