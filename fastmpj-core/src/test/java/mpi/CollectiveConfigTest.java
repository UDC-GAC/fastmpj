package mpi;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import es.udc.gac.fastmpj.xxdev.ConfigFile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of collectives.properties when the library starts: what it accepts, and that every mistake is an error that says
 * which key, which value and which file, and not an algorithm that is silently another one.
 */
class CollectiveConfigTest
{
    private static final String WHERE = "/opt/fmpj/conf/collectives.properties";

    private static Map<String, String> packaged()
    {
        return ConfigFile.load(CollectiveConfig.class, "collectives.properties");
    }

    private static Map<String, String> with(String... keysAndValues)
    {
        Map<String, String> values = packaged();

        for(int i = 0; i < keysAndValues.length; i += 2)
            values.put(keysAndValues[i], keysAndValues[i + 1]);

        return values;
    }

    private static String error(Map<String, String> values)
    {
        return assertThrows(MPIErrOther.class, () -> CollectiveConfig.validated(values, WHERE)).getMessage();
    }

    @Test
    void thePackagedFileIsValid()
    {
        Map<String, String> values = packaged();

        assertSame(values, CollectiveConfig.validated(values, WHERE));
    }

    /** The algorithms that the file lists in its comments, by operation: the documentation of the keys, which has to agree with what is accepted. */
    private static Map<String, Set<Integer>> listedInTheFile() throws IOException
    {
        Map<String, Set<Integer>> listed = new LinkedHashMap<>();
        Pattern header = Pattern.compile("#([A-Z_ ]+) algorithms:");
        Pattern algorithm = Pattern.compile("#\\s+private static final int \\w+\\s*=\\s*(\\d+);");
        String current = null;

        try(InputStream in = CollectiveConfig.class.getResourceAsStream("collectives.properties");
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)))
        {
            String line;

            while((line = reader.readLine()) != null)
            {
                Matcher h = header.matcher(line);

                if(h.matches())
                {
                    current = h.group(1).trim().toLowerCase();
                    listed.put(current, new LinkedHashSet<>());
                    continue;
                }

                Matcher a = algorithm.matcher(line);

                if(current != null && a.find())
                    listed.get(current).add(Integer.parseInt(a.group(1)));
            }
        }

        return listed;
    }

    @Test
    void theAlgorithmsThatAreAcceptedAreTheOnesThatTheFileLists() throws IOException
    {
        Map<String, Set<Integer>> listed = listedInTheFile();

        assertEquals(14, listed.size());
        assertEquals(56, listed.values().stream().mapToInt(Set::size).sum());

        for(Map.Entry<String, Set<Integer>> operation : listed.entrySet())
            assertEquals(operation.getValue(), CollectiveConfig.algorithms(operation.getKey()), operation.getKey());
    }

    @Test
    void everyListedAlgorithmIsAcceptedInEveryCellOfItsOperation() throws IOException
    {
        for(Map.Entry<String, Set<Integer>> operation : listedInTheFile().entrySet())
            for(int algorithm : operation.getValue())
            {
                Map<String, String> values = packaged();

                for(String cell : new String[] {"11", "12", "21", "22"})
                    if(values.containsKey(operation.getKey() + cell))
                        values.put(operation.getKey() + cell, String.valueOf(algorithm));

                CollectiveConfig.validated(values, WHERE);
            }
    }

    @Test
    void aNumberThatIsNotAnAlgorithmOfTheOperationIsAnError()
    {
        // 11 is the MST algorithm of Gather, not of Bcast; 999 and 0 are nothing
        for(String number : new String[] {"11", "999", "0", "-1"})
        {
            String message = error(with("bcast11", number));

            assertTrue(message.contains("bcast11=" + number), message);
            assertTrue(message.contains("Bcast"), message);
            assertTrue(message.contains(WHERE), message);
        }
    }

    @Test
    void theErrorSaysWhichNumbersAreValid()
    {
        assertTrue(error(with("bcast21", "99")).contains("1, 2, 3, 4, 5"));
    }

    @Test
    void aValueThatIsNotAnIntegerIsAnError()
    {
        for(String value : new String[] {"abc", "", "1.5", "0x3", "3,4"})
        {
            String message = error(with("bcast12", value));

            assertTrue(message.contains("bcast12=" + value), message);
        }
    }

    @Test
    void spacesAroundAValueAreNotAMistake()
    {
        CollectiveConfig.validated(with("bcast11", " 3 ", "bcastSize", "100  "), WHERE);
    }

    @Test
    void aKeyThatIsNotKnownIsAnError()
    {
        // a typo (a letter l for a 1), a different case, a name that is not an operation, and the keys that Barrier and Alltoallv do not have
        for(String key : new String[] {"bcast1l", "Bcast11", "bcast13", "broadcast11", "foo", "barrierSize", "barrier21", "barrier22", "alltoallvSize", "alltoallv21"})
        {
            String message = error(with(key, "1"));

            assertTrue(message.contains(key), message);
            assertTrue(message.contains(WHERE), message);
        }
    }

    @Test
    void theHintForAKeyThatIsNotKnownIsAboutTheOperationWhoseNameIsTheLongestMatch()
    {
        // alltoallv21 starts with alltoall too, but it is Alltoallv that does not have a cell 21
        String message = error(with("alltoallv21", "80"));

        assertTrue(message.contains("Alltoallv (they are alltoallvProc, alltoallv11, alltoallv12)"), message);
        assertTrue(!message.contains("alltoallSize"), message);
    }

    @Test
    void sizeAndProcessLimitsMustBePositive()
    {
        for(String key : new String[] {"bcastSize", "bcastProc", "alltoallvProc", "barrierProc"})
            for(String value : new String[] {"0", "-5"})
            {
                String message = error(with(key, value));

                assertTrue(message.contains(key + "=" + value), message);
            }

        CollectiveConfig.validated(with("bcastSize", "1", "bcastProc", "1"), WHERE);
    }

    @Test
    void everyMistakeIsReportedAtOnce()
    {
        String message = error(with("bcast11", "999", "gatherSize", "abc", "scatter1x", "1"));

        assertTrue(message.contains("bcast11=999"), message);
        assertTrue(message.contains("gatherSize=abc"), message);
        assertTrue(message.contains("scatter1x"), message);
    }

    @Test
    void theKeysThatEveryOperationHasAreAccepted()
    {
        Map<String, String> values = new HashMap<>();

        for(String operation : new String[] {"bcast", "gather", "scatter", "gatherv", "scatterv", "allgather", "allgatherv", "alltoall", "reduce", "allreduce",
                "reducescatter", "scan"})
            for(String suffix : new String[] {"Size", "Proc", "11", "12", "21", "22"})
                values.put(operation + suffix, suffix.length() == 2 ? String.valueOf(CollectiveConfig.algorithms(operation).iterator().next()) : "8");

        for(String operation : new String[] {"alltoallv", "barrier"})
            for(String suffix : new String[] {"Proc", "11", "12"})
                values.put(operation + suffix, suffix.length() == 2 ? String.valueOf(CollectiveConfig.algorithms(operation).iterator().next()) : "8");

        CollectiveConfig.validated(values, WHERE);
    }
}
