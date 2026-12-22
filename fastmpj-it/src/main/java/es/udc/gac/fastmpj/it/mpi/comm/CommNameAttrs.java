package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Intracomm;
import mpi.Keyval;
import mpi.MPI;
import mpi.Request;

/**
 * Names and attributes of a communicator (MPI-1.1 5.7 caching; MPI-2.0 8.4 names, as the Javadoc of {@code Comm} documents them):
 * a name is kept by its communicator only, and the predefined communicators have one; an attribute is stored with a key, by communicator,
 * replaced by a new value and removed by {@code Delete_attr}, and a key that no value has been stored for gives {@code null}; the
 * permanent attributes of {@code COMM_WORLD} are there and cannot be deleted (see also {@link AttrGet}).
 */
@MpiProgram(np = {1, 4})
public class CommNameAttrs
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();

        Check.equal("MPI.COMM_WORLD", MPI.COMM_WORLD.Get_name(), "the name of COMM_WORLD");
        Check.equal("MPI.COMM_SELF", MPI.COMM_SELF.Get_name(), "the name of COMM_SELF");
        Check.equal("MPI.COMM_NULL", MPI.COMM_NULL.Get_name(), "the name of COMM_NULL");

        Intracomm dup = (Intracomm) MPI.COMM_WORLD.clone();
        Intracomm made = MPI.COMM_WORLD.Create(MPI.COMM_WORLD.Group());

        Check.equal("", made.Get_name(), "the name of a communicator that has not been named");

        dup.Set_name("the copy");
        Check.equal("the copy", dup.Get_name(), "the name that was set");
        Check.equal("MPI.COMM_WORLD", MPI.COMM_WORLD.Get_name(), "the name of COMM_WORLD after naming a duplicate");
        Check.equal("", made.Get_name(), "the name of another communicator after naming a duplicate");

        dup.Set_name("another name, longer than the first");
        Check.equal("another name, longer than the first", dup.Get_name(), "the name that replaced the first");

        dup.Set_name("");
        Check.equal("", dup.Get_name(), "the empty name");

        attributes(made, dup);
        permanent(n, me);

        Check.done();
        MPI.Finalize();
    }

    private static void attributes(Intracomm comm, Intracomm other) throws Exception
    {
        Keyval key = MPI.Comm_create_keyval();
        Keyval second = MPI.Comm_create_keyval();

        Check.that(comm.Get_attr(key) == null, "an attribute that has not been set is not null");

        Object value = "one";

        comm.Set_attr(key, value);
        Check.that(comm.Get_attr(key) == value, "the attribute that was set is not the same object");
        Check.that(other.Get_attr(key) == null, "an attribute of a communicator shows in another one");
        Check.that(comm.Get_attr(second) == null, "the attribute of a key shows with another key");

        comm.Set_attr(second, Integer.valueOf(2));
        comm.Set_attr(key, "three");
        Check.equal("three", comm.Get_attr(key), "the attribute that replaced the first");
        Check.equal(Integer.valueOf(2), comm.Get_attr(second), "the attribute of the other key after replacing the first");

        other.Set_attr(key, "of the other");
        Check.equal("three", comm.Get_attr(key), "the attribute after setting that of another communicator");
        Check.equal("of the other", other.Get_attr(key), "the attribute of the other communicator");

        comm.Delete_attr(key);
        Check.that(comm.Get_attr(key) == null, "a deleted attribute is not null");
        Check.equal(Integer.valueOf(2), comm.Get_attr(second), "the attribute of the other key after deleting the first");
        Check.equal("of the other", other.Get_attr(key), "the attribute of the other communicator after deleting");

        comm.Set_attr(key, "again");
        Check.equal("again", comm.Get_attr(key), "the attribute set after deleting");

        MPI.Comm_free_keyval(second);
        Members.rejects("Get_attr with a key that has been freed", () -> comm.Get_attr(second));

        // The null communicator has no attributes, and asking for them is an error of MPI (an MPIException, not a NullPointerException)
        Members.rejects("Get_attr on the null communicator", () -> MPI.COMM_NULL.Get_attr(key));
        Members.rejects("Set_attr on the null communicator", () -> MPI.COMM_NULL.Set_attr(key, "x"));
        Members.rejects("Delete_attr on the null communicator", () -> MPI.COMM_NULL.Delete_attr(key));
    }

    /** The attributes of {@code COMM_WORLD} that MPI-1.1 5.7 requires (MPI-1.1 7.1.1 and 3.2.2 for the tag). */
    private static void permanent(int n, int me) throws Exception
    {
        Object tagUb = MPI.COMM_WORLD.Attr_get(MPI.TAG_UB);

        Check.that(tagUb instanceof Integer && (Integer) tagUb >= 32767, "TAG_UB is " + tagUb + ", the upper bound of the tags is at least 32767");

        int[] sent = {me}, received = new int[1];
        Request receive = MPI.COMM_SELF.Irecv(received, 0, 1, MPI.INT, 0, (Integer) tagUb);

        MPI.COMM_SELF.Send(sent, 0, 1, MPI.INT, 0, (Integer) tagUb);
        receive.Wait();
        Check.equal(me, received[0], "a message with the tag TAG_UB");

        Object host = MPI.COMM_WORLD.Attr_get(MPI.HOST);

        Check.that(host instanceof Integer && ((Integer) host == MPI.PROC_NULL || (Integer) host >= 0 && (Integer) host < n), "HOST is " + host);

        Object io = MPI.COMM_WORLD.Attr_get(MPI.IO);

        Check.that(io instanceof Integer && ((Integer) io == MPI.ANY_SOURCE || (Integer) io == MPI.PROC_NULL || (Integer) io >= 0 && (Integer) io < n), "IO is " + io);

        Check.that(MPI.COMM_WORLD.Attr_get(MPI.WTIME_IS_GLOBAL) instanceof Boolean, "WTIME_IS_GLOBAL is " + MPI.COMM_WORLD.Attr_get(MPI.WTIME_IS_GLOBAL));

        Object universe = MPI.COMM_WORLD.Get_attr(MPI.UNIVERSE_SIZE);

        Check.that(universe instanceof Integer && (Integer) universe >= n, "UNIVERSE_SIZE is " + universe);

        // TAG_UB, HOST, IO and WTIME_IS_GLOBAL are int keys for Attr_get only (mpiJava 1.2 5.7), so no call can delete them; UNIVERSE_SIZE is permanent too
        Members.rejects("deleting UNIVERSE_SIZE", () -> MPI.COMM_WORLD.Delete_attr(MPI.UNIVERSE_SIZE));
    }
}
