package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code Comm.Attr_get(int keyval)}, the only caching operation that mpiJava 1.2 keeps (5.7): the keys that the implementation predefines are the {@code int} constants
 * {@code MPI.TAG_UB}, {@code MPI.HOST} and {@code MPI.IO} (the class listing of mpiJava 1.2 declares them as {@code int}) and {@code MPI.WTIME_IS_GLOBAL} (the text of 5.7 names it
 * among the keys), and their values are attributes of {@code COMM_WORLD}
 * (MPI-1.3 7.1.2: "attached to the communicator MPI_COMM_WORLD"; {@code TAG_UB}, {@code HOST} and {@code WTIME_IS_GLOBAL} have the same value on all the processes of it, the tag
 * bound is at least 32767, and {@code WTIME_IS_GLOBAL} is a Boolean variable).
 * mpiJava does not say what the call gives for another communicator or for a key that is not predefined: MPI-1.3 5.7.1 has "flag = false" in the first case, which in Java is
 * {@code null} (as {@code Get_attr}), and a key that does not exist is erroneous.
 */
@MpiProgram(np = {1, 4})
public class AttrGet
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        int[] keys = {MPI.TAG_UB, MPI.HOST, MPI.IO, MPI.WTIME_IS_GLOBAL};

        Check.equal(keys.length, java.util.Arrays.stream(keys).distinct().count(), "the keys TAG_UB, HOST, IO and WTIME_IS_GLOBAL are not all different: " + java.util.Arrays.toString(keys));

        Object tagUb = MPI.COMM_WORLD.Attr_get(MPI.TAG_UB);
        Object host = MPI.COMM_WORLD.Attr_get(MPI.HOST);
        Object io = MPI.COMM_WORLD.Attr_get(MPI.IO);
        Object wtimeIsGlobal = MPI.COMM_WORLD.Attr_get(MPI.WTIME_IS_GLOBAL);

        Check.that(tagUb instanceof Integer && (Integer) tagUb >= 32767, "TAG_UB is " + tagUb);
        Check.that(host instanceof Integer && ((Integer) host == MPI.PROC_NULL || (Integer) host >= 0 && (Integer) host < n), "HOST is " + host);
        // Every process of FastMPJ can do the standard I/O of Java, and MPI-1.3 7.1.2 says that then the value is MPI_ANY_SOURCE
        Check.that(io instanceof Integer && (Integer) io == MPI.ANY_SOURCE, "IO is " + io + ", and it should be MPI.ANY_SOURCE (" + MPI.ANY_SOURCE + ")");

        // The clocks of the processes are not synchronized
        Check.that(Boolean.FALSE.equals(wtimeIsGlobal), "WTIME_IS_GLOBAL is " + wtimeIsGlobal + ", and it should be Boolean.FALSE");

        // The value of TAG_UB, HOST and WTIME_IS_GLOBAL is the same everywhere, and each key gives its own attribute
        int[] mine = {(Integer) tagUb, (Integer) host, (Boolean) wtimeIsGlobal ? 1 : 0}, all = new int[3 * n];

        MPI.COMM_WORLD.Allgather(mine, 0, 3, MPI.INT, all, 0, 3, MPI.INT);

        for(int r = 0; r < n; r++)
        {
            Check.equal(mine[0], all[3 * r], "TAG_UB of the process " + r);
            Check.equal(mine[1], all[3 * r + 1], "HOST of the process " + r);
            Check.equal(mine[2], all[3 * r + 2], "WTIME_IS_GLOBAL of the process " + r);
        }

        Check.that(!tagUb.equals(host) && !tagUb.equals(io), "TAG_UB gives the value of HOST or of IO (" + tagUb + "): the keys may be mixed up");
        // FastMPJ has no host process
        Check.equal(MPI.PROC_NULL, ((Integer) host).intValue(), "HOST: FastMPJ has no host process");

        // A message with the tag TAG_UB goes through
        int[] sent = {me}, received = new int[1];
        mpi.Request receive = MPI.COMM_SELF.Irecv(received, 0, 1, MPI.INT, 0, (Integer) tagUb);

        MPI.COMM_SELF.Send(sent, 0, 1, MPI.INT, 0, (Integer) tagUb);
        receive.Wait();
        Check.equal(me, received[0], "a message with the tag that Attr_get(TAG_UB) gives");

        // The attributes belong to COMM_WORLD: another communicator has none
        Intracomm half = MPI.COMM_WORLD.Split(me % 2, me);

        for(int key : keys)
        {
            Check.that(MPI.COMM_SELF.Attr_get(key) == null, "COMM_SELF has the attribute " + key);
            Check.that(half.Attr_get(key) == null, "a split of COMM_WORLD has the attribute " + key);
        }

        // A key that is not predefined does not exist
        for(int key : new int[] {-1, 0, 1000, Integer.MAX_VALUE, MPI.UNDEFINED})
            Members.rejects("Attr_get with the key " + key, () -> MPI.COMM_WORLD.Attr_get(key));

        Members.rejects("Attr_get on the null communicator", () -> MPI.COMM_NULL.Attr_get(MPI.TAG_UB));

        Check.done();
        MPI.Finalize();
    }
}
