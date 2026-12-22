package mpi;

import java.lang.reflect.Modifier;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.XxDevException;
import es.udc.gac.fastmpj.xxdev.XxDevTruncateException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The subclasses of {@code MPIException} that mpiJava 1.2 (7.3) defines, one for each standard error class of MPI-1.3 (7.3), and the class that each error of {@code mpi} throws. The errors that
 * need a communicator are checked by the program {@code it/mpi/env/ErrorClasses}.
 */
class MPIErrorClassesTest
{
    private static final String[] NAMES = {"Buffer", "Count", "Type", "Tag", "Comm", "Rank", "Request", "Root", "Group", "Op", "Topology", "Dims", "Arg", "Unknown", "Truncate", "Other", "Intern"};

    @AfterEach
    void detach()
    {
        MPI.Buffer_detach();
    }

    private static Class<?> errorClass(String name) throws ClassNotFoundException
    {
        return Class.forName("mpi.MPIErr" + name);
    }

    @Test
    void theSeventeenErrorClassesAreSubclassesOfMPIException() throws Exception
    {
        for(String name : NAMES)
        {
            Class<?> error = errorClass(name);

            assertSame(MPIException.class, error.getSuperclass(), "MPIErr" + name);
            assertTrue(Modifier.isPublic(error.getModifiers()), "MPIErr" + name + " is public");

            MPIException withMessage = (MPIException) error.getConstructor(String.class).newInstance("the message");
            MPIException withCause = (MPIException) error.getConstructor(String.class, Throwable.class).newInstance("the message", new XxDevException("the cause"));

            assertEquals("the message", withMessage.getMessage());
            assertNull(withMessage.getCause());
            assertEquals("the cause", withCause.getCause().getMessage());
        }
    }

    @Test
    void anyErrorIsStillCaughtAsMPIException()
    {
        try
        {
            throw new MPIErrRank("bad rank");
        }
        catch(MPIException e)
        {
            assertEquals("bad rank", e.getMessage());
        }
    }

    private static void rejects(Class<? extends MPIException> expected, String what, org.junit.jupiter.api.function.Executable action)
    {
        MPIException e = assertThrows(MPIException.class, action, what);

        assertEquals(expected, e.getClass(), what + ": " + e.getMessage());
    }

    private static Group group(int me, int... worldRanks)
    {
        ProcessID[] pids = new ProcessID[worldRanks.length];

        for(int i = 0; i < pids.length; i++)
            pids[i] = new ProcessID(worldRanks[i]);

        return new Group(pids, me);
    }

    @Test
    void groups()
    {
        Group group = group(0, 10, 11, 12);

        rejects(MPIErrGroup.class, "a group of an unknown kind", () -> new Group(12345));
        rejects(MPIErrGroup.class, "Translate_ranks with a null group", () -> Group.Translate_ranks(null, new int[] {0}, group));
        rejects(MPIErrGroup.class, "Compare with a null group", () -> Group.Compare(group, null));
        rejects(MPIErrGroup.class, "Union with a null group", () -> Group.Union(group, null));
        rejects(MPIErrGroup.class, "Intersection with a null group", () -> Group.Intersection(null, group));
        rejects(MPIErrGroup.class, "Difference with a null group", () -> Group.Difference(group, null));
        rejects(MPIErrRank.class, "Incl with a rank out of the group", () -> group.Incl(new int[] {3}));
        rejects(MPIErrRank.class, "Incl with a negative rank", () -> group.Incl(new int[] {-1}));
        rejects(MPIErrRank.class, "Excl with a rank out of the group", () -> group.Excl(new int[] {3}));
        rejects(MPIErrRank.class, "Translate_ranks with a rank out of the group", () -> Group.Translate_ranks(group, new int[] {3}, group));
        rejects(MPIErrRank.class, "Range_incl with a range out of the group", () -> group.Range_incl(new int[][] {{0, 5, 1}}));
        rejects(MPIErrArg.class, "Incl with a null array", () -> group.Incl(null));
        rejects(MPIErrArg.class, "Incl with a rank twice", () -> group.Incl(new int[] {1, 1}));
        rejects(MPIErrArg.class, "Incl with more ranks than the group has", () -> group.Incl(new int[] {0, 1, 2, 0}));
        rejects(MPIErrArg.class, "Range_incl with a stride of 0", () -> group.Range_incl(new int[][] {{0, 2, 0}}));
        rejects(MPIErrArg.class, "Range_incl with a range that is not a triplet", () -> group.Range_incl(new int[][] {{0, 2}}));
    }

    @Test
    void datatypeConstructors()
    {
        rejects(MPIErrCount.class, "Contiguous with a negative count", () -> Datatype.Contiguous(-1, MPI.INT));
        rejects(MPIErrCount.class, "Vector with a negative count", () -> Datatype.Vector(-1, 1, 1, MPI.INT));
        rejects(MPIErrType.class, "Contiguous of a null type", () -> Datatype.Contiguous(2, null));
        rejects(MPIErrType.class, "Vector of a null type", () -> Datatype.Vector(2, 1, 1, null));
        rejects(MPIErrType.class, "Struct of blocks of different base types", () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 1}, new Datatype[] {MPI.INT, MPI.DOUBLE}));
        rejects(MPIErrArg.class, "Vector with a negative block length", () -> Datatype.Vector(2, -1, 1, MPI.INT));
        rejects(MPIErrArg.class, "Indexed with null arrays", () -> Datatype.Indexed(null, null, MPI.INT));
        rejects(MPIErrArg.class, "Indexed with arrays of different lengths", () -> Datatype.Indexed(new int[] {1}, new int[] {0, 1}, MPI.INT));
        rejects(MPIErrArg.class, "Struct with a null array of types", () -> Datatype.Struct(new int[] {1}, new int[] {0}, null));
        rejects(MPIErrCount.class, "a vector type with more elements than an int", () -> Datatype.Vector(1 << 20, 1 << 20, 1, MPI.INT));
    }

    @Test
    void theTypesThatHaveNoArrayAreTypeErrors()
    {
        for(Datatype type : new Datatype[] {MPI.LB, MPI.UB})
        {
            rejects(MPIErrType.class, "createArray of " + type.Get_name(), () -> type.createArray(2));
            rejects(MPIErrType.class, "pack of " + type.Get_name(), () -> type.pack(new byte[2], 0, 2, new byte[8], 0));
            rejects(MPIErrType.class, "unpack of " + type.Get_name(), () -> type.unpack(new byte[8], 0, new byte[2], 0, 2));
        }
    }

    @Test
    void aBufferThatCannotHoldWhatIsAskedIsABufferError()
    {
        for(Datatype type : new Datatype[] {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.BOOLEAN, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE})
        {
            Object data = type.createArray(4);
            byte[] room = new byte[64];

            rejects(MPIErrBuffer.class, "pack of " + type.Get_name() + " from an array that is too short", () -> type.pack(data, 2, 4, room, 0));
            rejects(MPIErrBuffer.class, "pack of " + type.Get_name() + " into too few bytes", () -> type.pack(data, 0, 4, new byte[2], 0));
            rejects(MPIErrBuffer.class, "pack of " + type.Get_name() + " from what is not an array", () -> type.pack("not an array", 0, 1, room, 0));
            rejects(MPIErrBuffer.class, "unpack of " + type.Get_name() + " from too few bytes", () -> type.unpack(new byte[1], 0, data, 0, 4));
            rejects(MPIErrBuffer.class, "unpack of " + type.Get_name() + " into an array that is too short", () -> type.unpack(room, 0, data, 2, 4));
        }
    }

    @Test
    void anObjectThatCannotBeSerializedIsATypeError()
    {
        rejects(MPIErrType.class, "pack of an object that is not Serializable", () -> MPI.OBJECT.pack(new Object[] {"fine", new Object()}, 0, 2, new byte[64], 0));
        rejects(MPIErrType.class, "pack of a single object that is not Serializable", () -> MPI.OBJECT.pack(new Object(), 0, 1, new byte[64], 0));
        assertEquals(MPIErrType.class, MPIException.of(new XxDevException(new java.io.NotSerializableException("java.lang.Object"))).getClass());
        assertEquals(MPIErrOther.class, MPIException.of(new XxDevException(new java.io.IOException("broken pipe"))).getClass());
    }

    @Test
    void anOperationThatIsNotDefinedForATypeIsAnOpError()
    {
        rejects(MPIErrOp.class, "SUM on OBJECT", () -> MPI.SUM.perform(new Object[1], 0, new Object[1], 0, 1, MPI.OBJECT));
        rejects(MPIErrOp.class, "BAND on DOUBLE", () -> MPI.BAND.perform(new double[1], 0, new double[1], 0, 1, MPI.DOUBLE));
        rejects(MPIErrOp.class, "LAND on INT", () -> MPI.LAND.perform(new int[1], 0, new int[1], 0, 1, MPI.INT));
        rejects(MPIErrOp.class, "MAXLOC on INT", () -> MPI.MAXLOC.perform(new int[2], 0, new int[2], 0, 1, MPI.INT));
        rejects(MPIErrOp.class, "MAX on a derived type", () -> MPI.MAX.perform(new int[4], 0, new int[4], 0, 1, new Contiguous(2, MPI.INT)));
    }

    @Test
    void theDimensionsOfAGridAreDimsErrors()
    {
        rejects(MPIErrDims.class, "Dims_create with a null array", () -> Cartcomm.Dims_create(6, null));
        rejects(MPIErrDims.class, "Dims_create with no dimensions", () -> Cartcomm.Dims_create(6, new int[0]));
        rejects(MPIErrDims.class, "Dims_create with a negative dimension", () -> Cartcomm.Dims_create(6, new int[] {-1, 0}));
        rejects(MPIErrDims.class, "Dims_create with dimensions that do not divide the nodes", () -> Cartcomm.Dims_create(7, new int[] {2, 0}));
    }

    @Test
    void theBufferOfTheBufferedSends()
    {
        rejects(MPIErrBuffer.class, "attaching null", () -> MPI.Buffer_attach((byte[]) null));
        rejects(MPIErrBuffer.class, "attaching null", () -> MPI.Buffer_attach((BufferMPI) null));

        MPI.Buffer_attach(new byte[10]);
        rejects(MPIErrBuffer.class, "attaching a second buffer", () -> MPI.Buffer_attach(new byte[10]));
    }

    @Test
    void usingMPIOutOfItsLifeIsAnOtherError()
    {
        rejects(MPIErrOther.class, "Finalize before Init", MPI::Finalize);
        rejects(MPIErrArg.class, "Init_thread with a level that does not exist", () -> MPI.Init_thread(new String[0], 99));
    }

    @Test
    void aFailureOfTheDeviceIsAnOtherErrorAndATruncationIsATruncateError()
    {
        assertEquals(MPIErrOther.class, MPIException.of(new XxDevException("connection lost")).getClass());
        assertEquals(MPIErrTruncate.class, MPIException.of(new XxDevTruncateException("message truncated")).getClass());
        assertEquals("message truncated", MPIException.of(new XxDevTruncateException("message truncated")).getCause().getMessage());
    }
}
