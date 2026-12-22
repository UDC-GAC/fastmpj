package mpi;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The automatic choice of the algorithm of a collective ({@code Intracomm.selectAlgorithm}) follows the table that {@code collectives.properties} describes: with the number of processes
 * below {@code <collective>Proc} and a message smaller than {@code <collective>Size}, {@code <collective>11}; with the processes at or over the limit, {@code 12}; with the message at or over
 * its limit, {@code 21} and {@code 22}. The barrier and {@code Alltoallv} only look at the processes. The method is private, so it is called by reflection; the expected values are read from the file that the
 * jar carries, by this test and not by the library.
 */
class CollectiveSelectionTest
{
    /** The collective, its tag in {@code Intracomm}, whether the message size takes part in the choice, and the range of the numbers of its algorithms. */
    private static final Object[][] COLLECTIVES = {{"bcast", "BCAST_TAG", true, 1, 5}, {"gather", "GATHER_TAG", true, 10, 13}, {"scatter", "SCATTER_TAG", true, 20, 21},
            {"gatherv", "GATHERV_TAG", true, 30, 33}, {"scatterv", "SCATTERV_TAG", true, 40, 41}, {"allgather", "ALLGATHER_TAG", true, 50, 55},
            {"allgatherv", "ALLGATHERV_TAG", true, 60, 65}, {"alltoall", "ALLTOALL_TAG", true, 70, 73}, {"alltoallv", "ALLTOALLV_TAG", false, 80, 83},
            {"reduce", "REDUCE_TAG", true, 90, 92}, {"allreduce", "ALLREDUCE_TAG", true, 100, 104}, {"reducescatter", "REDUCE_SCATTER_TAG", true, 110, 114},
            {"scan", "SCAN_TAG", true, 120, 121}, {"barrier", "BARRIER_TAG", false, 130, 133}};

    private static final Properties FILE = new Properties();

    private static Method select;
    private static Intracomm comm;

    /** The table that the library read, which the tests with their own table change and put back. */
    private static Map<String, String> table;
    private static Map<String, String> original;

    // The static field is read by reflection, so the compiler cannot check the type of the map
    @SuppressWarnings("unchecked")
    @BeforeAll
    static void loadTheFileAndTheMethod() throws Exception
    {
        try(InputStream in = Intracomm.class.getResourceAsStream("/mpi/collectives.properties"))
        {
            assertNotNull(in, "the jar carries mpi/collectives.properties");
            FILE.load(in);
        }

        Field properties = Intracomm.class.getDeclaredField("properties");

        properties.setAccessible(true);
        table = (Map<String, String>) properties.get(null);
        original = new HashMap<>(table);
        select = Intracomm.class.getDeclaredMethod("selectAlgorithm", int.class, int.class, int.class);
        select.setAccessible(true);
        comm = new Intracomm();
    }

    private static int tag(String field) throws Exception
    {
        java.lang.reflect.Field f = Intracomm.class.getDeclaredField(field);

        f.setAccessible(true);

        return f.getInt(null);
    }

    private static int select(int tag, int processes, int size) throws Throwable
    {
        try
        {
            return (Integer) select.invoke(comm, tag, processes, size);
        }
        catch(InvocationTargetException e)
        {
            throw e.getCause();
        }
    }

    private static int number(String key)
    {
        String value = FILE.getProperty(key);

        assertNotNull(value, key + " is in collectives.properties");

        return Integer.parseInt(value.trim());
    }

    @Test
    void theFileSaysTheFourAlgorithmsAndTheLimitsOfEveryCollective()
    {
        for(Object[] c : COLLECTIVES)
        {
            String name = (String) c[0];

            assertTrue(number(name + "Proc") > 0, name + "Proc");

            if((Boolean) c[2])
                assertTrue(number(name + "Size") > 0, name + "Size");

            for(String cell : new String[] {"11", "12", "21", "22"})
            {
                if(!(Boolean) c[2] && cell.charAt(0) == '2')
                    continue;

                int algorithm = number(name + cell);

                assertTrue(algorithm >= (Integer) c[3] && algorithm <= (Integer) c[4], name + cell + "=" + algorithm + " is not an algorithm of " + name);
            }
        }
    }

    @Test
    void theCellOfTheTableIsChosenByTheProcessesAndTheSizeOfTheMessage() throws Throwable
    {
        for(Object[] c : COLLECTIVES)
        {
            String name = (String) c[0];
            int tag = tag((String) c[1]), procs = number(name + "Proc"), size = (Boolean) c[2] ? number(name + "Size") : 0;

            if((Boolean) c[2])
            {
                assertEquals(number(name + "11"), select(tag, procs - 1, size - 1), name + ": few processes, small message");
                assertEquals(number(name + "12"), select(tag, procs, size - 1), name + ": many processes, small message");
                assertEquals(number(name + "21"), select(tag, procs - 1, size), name + ": few processes, large message");
                assertEquals(number(name + "22"), select(tag, procs, size), name + ": many processes, large message");
                assertEquals(number(name + "11"), select(tag, 1, 0), name + ": one process and no data");
                assertEquals(number(name + "22"), select(tag, 100000, Integer.MAX_VALUE), name + ": many processes and a huge message");
            }
            else
            {
                assertEquals(number(name + "11"), select(tag, procs - 1, 0), name + ": few processes");
                assertEquals(number(name + "12"), select(tag, procs, 0), name + ": many processes");
                assertEquals(number(name + "11"), select(tag, procs - 1, Integer.MAX_VALUE), name + ": the size does not matter, few processes");
                assertEquals(number(name + "12"), select(tag, procs, Integer.MAX_VALUE), name + ": the size does not matter, many processes");
            }
        }
    }

    @AfterEach
    void putBackTheTable() throws Exception
    {
        table.clear();
        table.putAll(original);
        setAutomatic(true);
    }

    private static void setAutomatic(boolean automatic) throws Exception
    {
        Field f = Intracomm.class.getDeclaredField("SELECT_AUTO");

        f.setAccessible(true);
        f.setBoolean(null, automatic);
    }

    private static int option(String collective) throws Exception
    {
        Field f = Intracomm.class.getDeclaredField("option" + Character.toUpperCase(collective.charAt(0)) + collective.substring(1));

        f.setAccessible(true);

        return f.getInt(null);
    }

    /** A table in which every limit and every cell of every collective has a number of its own, so that a cell cannot be taken for another. */
    @Test
    void everyCellAndEveryLimitIsReadFromItsOwnKey() throws Throwable
    {
        table.clear();

        for(int k = 0; k < COLLECTIVES.length; k++)
        {
            String name = (String) COLLECTIVES[k][0];

            table.put(name + "Size", String.valueOf(100 + k));
            table.put(name + "Proc", String.valueOf(10 + k));

            for(int cell = 0; cell < 4; cell++)
                table.put(name + new String[] {"11", "12", "21", "22"}[cell], String.valueOf(1000 + k * 10 + cell));
        }

        for(int k = 0; k < COLLECTIVES.length; k++)
        {
            Object[] c = COLLECTIVES[k];
            int tag = tag((String) c[1]), procs = 10 + k, size = 100 + k;

            if((Boolean) c[2])
            {
                assertEquals(1000 + k * 10, select(tag, procs - 1, size - 1), c[0] + " 11");
                assertEquals(1000 + k * 10 + 1, select(tag, procs, size - 1), c[0] + " 12");
                assertEquals(1000 + k * 10 + 2, select(tag, procs - 1, size), c[0] + " 21");
                assertEquals(1000 + k * 10 + 3, select(tag, procs, size), c[0] + " 22");
            }
            else
            {
                assertEquals(1000 + k * 10, select(tag, procs - 1, size), c[0] + " 11");
                assertEquals(1000 + k * 10 + 1, select(tag, procs, size), c[0] + " 12");
            }
        }
    }

    @Test
    void aKeyThatIsMissingOrIsNotANumberGivesTheDefaultsOfTheLibrary() throws Throwable
    {
        for(Object[] c : COLLECTIVES)
        {
            String name = (String) c[0];
            int tag = tag((String) c[1]);

            table.clear();
            assertEquals(option(name), select(tag, 8, 100), name + " without a table");
            assertEquals(option(name), select(tag, 100000, 100000), name + " without a table, large");

            for(String key : original.keySet())
                table.put(key, "not a number");

            assertEquals(option(name), select(tag, 8, 100), name + " with a table that is not numbers");
        }
    }

    /** Without a table the limits are 512 for the size and 16 for the processes: a message of 511 and 15 processes go to the first cell, which then is the default algorithm. */
    @Test
    void theDefaultLimitsAre512ElementsAnd16Processes() throws Throwable
    {
        table.clear();
        table.put("bcast11", "11");
        table.put("bcast12", "12");
        table.put("bcast21", "21");
        table.put("bcast22", "22");

        assertEquals(11, select(tag("BCAST_TAG"), 15, 511));
        assertEquals(12, select(tag("BCAST_TAG"), 16, 511));
        assertEquals(21, select(tag("BCAST_TAG"), 15, 512));
        assertEquals(22, select(tag("BCAST_TAG"), 16, 512));
    }

    @Test
    void whenTheChoiceIsManualTheTableIsNotUsed() throws Throwable
    {
        setAutomatic(false);

        for(Object[] c : COLLECTIVES)
            assertEquals(option((String) c[0]), select(tag((String) c[1]), 1, 0), c[0] + " with the manual selection");
    }

    @Test
    void aTagThatIsNotACollectiveIsAnError()
    {
        assertThrows(MPIException.class, () -> select(12345, 4, 4));
    }
}
