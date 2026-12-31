package es.udc.gac.fastmpj.xxdev;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The helpers that the devices share: the type of a buffer and the check of its range, the sizes of the types, the serialization of the objects (the message of an {@code MPI.OBJECT} is
 * one stream of serialized objects, whose number the receiver only knows by reading it) and the properties that the runtime gives to each rank.
 */
class DeviceUtilTest
{
    private static final String[] PROPERTIES = {"mpj.rank", "mpj.nprocs", "mpj.hostfile", "xxdev.psl", "xxdev.dev", "xxdev.port"};

    @TempDir
    Path directory;

    /** The values that were read are kept in static fields, so each test starts from a clean state. */
    @AfterEach
    void forgetTheProperties() throws Exception
    {
        for(String property : PROPERTIES)
            System.clearProperty(property);

        for(String field : new String[] {"rank", "nprocs", "hostfile"})
        {
            Field f = DeviceUtil.class.getDeclaredField(field);

            f.setAccessible(true);
            f.set(null, field.equals("hostfile") ? null : Integer.valueOf(-1));
        }
    }

    @Test
    void theTypeOfABufferIsThatOfItsComponentAndEveryReferenceIsAnObject()
    {
        assertEquals(DeviceUtil.BYTE_TYPE, DeviceUtil.getDatatype(new byte[2], 0, 2));
        assertEquals(DeviceUtil.INTEGER_TYPE, DeviceUtil.getDatatype(new int[2], 0, 2));
        assertEquals(DeviceUtil.DOUBLE_TYPE, DeviceUtil.getDatatype(new double[2], 0, 2));
        assertEquals(DeviceUtil.FLOAT_TYPE, DeviceUtil.getDatatype(new float[2], 0, 2));
        assertEquals(DeviceUtil.LONG_TYPE, DeviceUtil.getDatatype(new long[2], 0, 2));
        assertEquals(DeviceUtil.SHORT_TYPE, DeviceUtil.getDatatype(new short[2], 0, 2));
        assertEquals(DeviceUtil.BOOLEAN_TYPE, DeviceUtil.getDatatype(new boolean[2], 0, 2));
        assertEquals(DeviceUtil.CHAR_TYPE, DeviceUtil.getDatatype(new char[2], 0, 2));
        assertEquals(DeviceUtil.OBJECT_TYPE, DeviceUtil.getDatatype(new Object[2], 0, 2));
        assertEquals(DeviceUtil.OBJECT_TYPE, DeviceUtil.getDatatype(new String[2], 0, 2));
        assertEquals(DeviceUtil.OBJECT_TYPE, DeviceUtil.getDatatype(new int[2][2], 0, 2), "an array of arrays is an array of objects");
    }

    @Test
    void aRangeThatFitsInTheArrayIsAccepted()
    {
        assertEquals(DeviceUtil.INTEGER_TYPE, DeviceUtil.getDatatype(new int[10], 0, 10));
        assertEquals(DeviceUtil.INTEGER_TYPE, DeviceUtil.getDatatype(new int[10], 4, 6));
        assertEquals(DeviceUtil.INTEGER_TYPE, DeviceUtil.getDatatype(new int[10], 10, 0), "nothing from the end of the array");
        assertEquals(DeviceUtil.INTEGER_TYPE, DeviceUtil.getDatatype(new int[0], 0, 0));
    }

    @Test
    void aBufferThatIsNotUsableOrARangeOutsideOfItIsAnError()
    {
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(null, 0, 0));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype("not an array", 0, 1));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], -1, 2));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], 0, -1));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], 0, 11));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], 5, 6));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], 11, 0));
    }

    @Test
    void aRangeWhoseEndDoesNotFitInAnIntIsAnErrorToo()
    {
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], Integer.MAX_VALUE, 2));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], 2, Integer.MAX_VALUE));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatype(new int[10], Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    void theSizeOfATypeIsThatOfThePrimitiveAndAnObjectHasNone()
    {
        assertEquals(1, DeviceUtil.getDatatypeSize(DeviceUtil.BYTE_TYPE));
        assertEquals(1, DeviceUtil.getDatatypeSize(DeviceUtil.BOOLEAN_TYPE));
        assertEquals(2, DeviceUtil.getDatatypeSize(DeviceUtil.CHAR_TYPE));
        assertEquals(2, DeviceUtil.getDatatypeSize(DeviceUtil.SHORT_TYPE));
        assertEquals(4, DeviceUtil.getDatatypeSize(DeviceUtil.INTEGER_TYPE));
        assertEquals(4, DeviceUtil.getDatatypeSize(DeviceUtil.FLOAT_TYPE));
        assertEquals(8, DeviceUtil.getDatatypeSize(DeviceUtil.LONG_TYPE));
        assertEquals(8, DeviceUtil.getDatatypeSize(DeviceUtil.DOUBLE_TYPE));
        assertEquals(0, DeviceUtil.getDatatypeSize(DeviceUtil.OBJECT_TYPE));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatypeSize(-1));
        assertThrows(XxDevException.class, () -> DeviceUtil.getDatatypeSize(99));
    }

    @Test
    void everyTypeHasItsOwnNameAndAnUnknownTypeIsAnError()
    {
        int[] types = {DeviceUtil.BYTE_TYPE, DeviceUtil.BOOLEAN_TYPE, DeviceUtil.CHAR_TYPE, DeviceUtil.SHORT_TYPE, DeviceUtil.INTEGER_TYPE, DeviceUtil.FLOAT_TYPE, DeviceUtil.LONG_TYPE,
                DeviceUtil.DOUBLE_TYPE, DeviceUtil.OBJECT_TYPE};
        String[] names = {"BYTE_TYPE", "BOOLEAN_TYPE", "CHAR_TYPE", "SHORT_TYPE", "INTEGER_TYPE", "FLOAT_TYPE", "LONG_TYPE", "DOUBLE_TYPE", "OBJECT_TYPE"};

        for(int i = 0; i < types.length; i++)
            assertEquals(names[i], DeviceUtil.datatype2String(types[i]));

        assertThrows(XxDevException.class, () -> DeviceUtil.datatype2String(99));
    }

    @Test
    void objectsAreSerializedFromTheOffsetAndComeBackInOrder()
    {
        Object[] objects = {"skipped", "a", Integer.valueOf(2), new int[] {3, 4}, null, new String[] {"x", "y"}, "skipped too"};
        byte[] bytes = DeviceUtil.Serialize(objects, 1, 5);
        Object[] got = new Object[8];

        assertEquals(5, DeviceUtil.Deserialize(bytes, got, 2, 5));
        assertNull(got[0]);
        assertNull(got[1]);
        assertEquals("a", got[2]);
        assertEquals(Integer.valueOf(2), got[3]);
        assertArrayEquals(new int[] {3, 4}, (int[]) got[4]);
        assertNull(got[5]);
        assertArrayEquals(new String[] {"x", "y"}, (String[]) got[6]);
        assertNull(got[7]);
    }

    @Test
    void aStreamOfFewerObjectsThanTheReceiveAcceptsGivesTheNumberThatItHas()
    {
        byte[] bytes = DeviceUtil.Serialize(new Object[] {"a", "b", "c"}, 0, 3);
        Object[] got = new Object[6];
        boolean[] truncated = new boolean[1];

        assertEquals(3, DeviceUtil.Deserialize(bytes, got, 0, 6));
        assertEquals(3, DeviceUtil.Deserialize(bytes, new Object[6], 0, 6, truncated));
        assertFalse(truncated[0]);
        assertEquals("c", got[2]);
        assertNull(got[3]);
    }

    @Test
    void aStreamOfMoreObjectsThanTheReceiveAcceptsIsReportedAsTruncated()
    {
        byte[] bytes = DeviceUtil.Serialize(new Object[] {"a", "b", "c"}, 0, 3);
        Object[] got = new Object[2];
        boolean[] truncated = new boolean[1];

        assertEquals(2, DeviceUtil.Deserialize(bytes, got, 0, 2, truncated));
        assertTrue(truncated[0]);
        assertEquals("b", got[1]);

        truncated[0] = false;
        assertEquals(3, DeviceUtil.Deserialize(bytes, new Object[3], 0, 3, truncated));
        assertFalse(truncated[0], "exactly as many objects as the receive accepts is not truncated");
    }

    @Test
    void noObjectsAreAnEmptyStreamThatHasNone()
    {
        byte[] bytes = DeviceUtil.Serialize(new Object[3], 0, 0);

        assertEquals(0, DeviceUtil.Deserialize(bytes, new Object[3], 0, 3));
    }

    @Test
    void anObjectThatCannotBeSerializedOrBytesThatAreNotAStreamAreAnError()
    {
        assertThrows(XxDevException.class, () -> DeviceUtil.Serialize(new Object[] {new Object()}, 0, 1));
        assertThrows(XxDevException.class, () -> DeviceUtil.Deserialize(new byte[] {1, 2, 3, 4, 5}, new Object[2], 0, 2));
    }

    @Test
    void theRankAndTheOtherPropertiesComeFromTheRuntime()
    {
        System.setProperty("mpj.rank", "3");
        System.setProperty("mpj.nprocs", "5");
        System.setProperty("xxdev.psl", "65536");
        System.setProperty("xxdev.dev", "niodev");
        System.setProperty("xxdev.port", "20001");
        System.setProperty("mpj.hostfile", "/some/file");

        assertEquals(3, DeviceUtil.getRank());
        assertEquals(5, DeviceUtil.getNprocs());
        assertEquals(65536, DeviceUtil.getPsl(1000));
        assertEquals("niodev", DeviceUtil.getDeviceName());
        assertEquals(20001, DeviceUtil.getPort());
        assertEquals("/some/file", DeviceUtil.getMachineFile());

        ProcessID[] pids = DeviceUtil.getPIDs();

        assertEquals(5, pids.length);

        for(int i = 0; i < pids.length; i++)
            assertEquals(i, pids[i].getRank());
    }

    /** The warnings that DeviceUtil logs while the action runs. */
    private static List<String> warningsOf(Runnable action)
    {
        List<String> messages = new ArrayList<>();
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger(DeviceUtil.class.getName());
        java.util.logging.Handler handler = new java.util.logging.Handler()
        {
            @Override
            public void publish(java.util.logging.LogRecord record)
            {
                if(record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue())
                    messages.add(record.getMessage());
            }

            @Override
            public void flush()
            {
            }

            @Override
            public void close()
            {
            }
        };

        logger.addHandler(handler);

        try
        {
            action.run();
        }
        finally
        {
            logger.removeHandler(handler);
        }

        return messages;
    }

    @Test
    void aSwitchLimitInsideTheRangeOfTheDeviceIsUsedAsItIsWithoutAWarning()
    {
        System.setProperty("xxdev.psl", "65536");

        List<String> warnings = warningsOf(() -> assertEquals(65536, DeviceUtil.getPsl(1000, 24, 262144)));

        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void aSwitchLimitBelowTheMinimumOfTheDeviceIsRaisedAndTheUserIsTold()
    {
        System.setProperty("xxdev.psl", "16");

        List<String> warnings = warningsOf(() -> assertEquals(24, DeviceUtil.getPsl(1000, 24, 262144)));

        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("16") && warnings.get(0).contains("24") && warnings.get(0).contains("262144"), warnings.get(0));
    }

    @Test
    void aSwitchLimitAboveTheMaximumOfTheDeviceIsLoweredAndTheUserIsTold()
    {
        System.setProperty("xxdev.psl", "1048576");

        List<String> warnings = warningsOf(() -> assertEquals(262144, DeviceUtil.getPsl(1000, 24, 262144)));

        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("1048576") && warnings.get(0).contains("262144"), warnings.get(0));
    }

    @Test
    void withoutLimitsOfItsOwnADeviceOnlyGetsTheTechnicalOnes()
    {
        System.setProperty("xxdev.psl", "1");
        assertEquals(1, DeviceUtil.getPsl(1000));

        System.setProperty("xxdev.psl", String.valueOf(DeviceUtil.MAX_PSL));
        assertEquals(DeviceUtil.MAX_PSL, DeviceUtil.getPsl(1000));

        System.setProperty("xxdev.psl", String.valueOf(Integer.MAX_VALUE));
        assertEquals(DeviceUtil.MAX_PSL, DeviceUtil.getPsl(1000));
    }

    @Test
    void theLimitsOfADeviceNeverGoBeyondTheTechnicalOnes()
    {
        System.setProperty("xxdev.psl", String.valueOf(Integer.MAX_VALUE));
        assertEquals(DeviceUtil.MAX_PSL, DeviceUtil.getPsl(1000, 1, Integer.MAX_VALUE));

        System.setProperty("xxdev.psl", "-3");
        assertEquals(1, DeviceUtil.getPsl(50, -5, 100));
    }

    /** The runtime gives a 0 when the user did not choose a limit, and each device has its own: nothing was changed, so there is nothing to tell. */
    @Test
    void withoutALimitOfTheUserTheDeviceGetsItsOwnWithoutAWarning()
    {
        System.setProperty("xxdev.psl", "0");
        System.setProperty("mpj.rank", "0");

        List<String> warnings = new ArrayList<>();
        List<String> notices = noticesOf(() -> warnings.addAll(warningsOf(() ->
        {
            assertEquals(8192, DeviceUtil.getPsl(8192));
            assertEquals(65536, DeviceUtil.getPsl(65536, 24, 262144));
        })));

        assertEquals(List.of(), warnings);
        assertEquals(List.of(), notices);
    }

    /** What the action writes to the standard error. */
    private static String standardErrorOf(Runnable action)
    {
        java.io.PrintStream previous = System.err;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();

        System.setErr(new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8));

        try
        {
            action.run();
        }
        finally
        {
            System.setErr(previous);
        }

        return captured.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** The log of FastMPJ is off by default, so the notice has to reach the user some other way; every rank reads the limit, only the first one tells. */
    @Test
    void theUserIsToldOnTheStandardErrorByTheFirstRankOnly()
    {
        System.setProperty("xxdev.psl", "1048576");

        System.setProperty("mpj.rank", "0");
        List<String> first = noticesOf(() -> assertEquals(262144, DeviceUtil.getPsl(1000, 24, 262144)));

        assertEquals(1, first.size(), first.toString());
        assertTrue(first.get(0).contains("1048576") && first.get(0).contains("262144"), first.get(0));

        System.setProperty("mpj.rank", "3");
        assertEquals(List.of(), noticesOf(() -> assertEquals(262144, DeviceUtil.getPsl(1000, 24, 262144))));

        System.setProperty("xxdev.psl", "65536");
        System.setProperty("mpj.rank", "0");
        assertEquals(List.of(), noticesOf(() -> assertEquals(65536, DeviceUtil.getPsl(1000, 24, 262144))));
    }

    /** The lines of the notice of FastMPJ; the logger of java.util.logging may write the same warning to the standard error as well. */
    private static List<String> noticesOf(Runnable action)
    {
        return standardErrorOf(action).lines().filter(line -> line.startsWith("FastMPJ: warning:")).collect(java.util.stream.Collectors.toList());
    }

    @Test
    void aPropertyThatTheRuntimeDidNotSetIsAnErrorThatSaysWhich()
    {
        assertTrue(assertThrows(XxDevException.class, DeviceUtil::getRank).getMessage().contains("#1"));
        assertTrue(assertThrows(XxDevException.class, DeviceUtil::getNprocs).getMessage().contains("#2"));
        assertTrue(assertThrows(XxDevException.class, () -> DeviceUtil.getPsl(1000)).getMessage().contains("#3"));
        assertTrue(assertThrows(XxDevException.class, DeviceUtil::getMachineFile).getMessage().contains("#4"));
        assertTrue(assertThrows(XxDevException.class, DeviceUtil::getDeviceName).getMessage().contains("#5"));
        assertTrue(assertThrows(XxDevException.class, DeviceUtil::getPort).getMessage().contains("#6"));
    }

    @Test
    void theMachineFileHasOneMachinePerProcessWithoutCommentsOrBlanks() throws IOException
    {
        Path file = Files.writeString(directory.resolve("machines"), "# the machines of the job\n\nnode1\n  node2  \n# another comment\nnode3\n");

        System.setProperty("mpj.hostfile", file.toString());
        System.setProperty("mpj.nprocs", "3");

        assertArrayEquals(new String[] {"node1", "node2", "node3"}, DeviceUtil.readMachineFile());
    }

    @Test
    void aMachineFileThatDoesNotExistIsAnErrorThatNamesIt()
    {
        String missing = directory.resolve("nothing").toString();

        System.setProperty("mpj.hostfile", missing);
        System.setProperty("mpj.nprocs", "2");

        assertTrue(assertThrows(XxDevException.class, DeviceUtil::readMachineFile).getMessage().contains(missing));
    }
}
