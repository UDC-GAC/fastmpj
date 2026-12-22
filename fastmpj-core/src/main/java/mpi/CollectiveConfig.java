package mpi;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import es.udc.gac.fastmpj.xxdev.ConfigFile;

/**
 * The configuration of the collectives (collectives.properties), checked when the library starts: every key has to be one of an
 * operation and every value has to be what the key takes. A mistake is an error that names the key, the value and the file, as in the
 * configuration of the runtime, and not an algorithm that is silently another one.
 * <p>
 * The algorithms of each operation are the ones that the file lists in its comments, which a test keeps in agreement.
 */
final class CollectiveConfig
{
    private static final class Operation
    {
        final String prefix;
        final String name;
        /** False for Barrier and Alltoallv, whose algorithm does not depend on the size of a message: they only have the cells 11 and 12. */
        final boolean bySize;
        final Set<Integer> algorithms = new LinkedHashSet<>();

        Operation(String prefix, String name, boolean bySize)
        {
            this.prefix = prefix;
            this.name = name;
            this.bySize = bySize;
        }

        List<String> suffixes()
        {
            return bySize ? Arrays.asList("Size", "Proc", "11", "12", "21", "22") : Arrays.asList("Proc", "11", "12");
        }
    }

    private static final Map<String, Operation> OPERATIONS = new LinkedHashMap<>();

    static
    {
        add("bcast", "Bcast", true,
                Intracomm.MST_BCAST, Intracomm.NB_BCAST, Intracomm.B_BCAST, Intracomm.DUP_BCAST, Intracomm.FaT_BCAST);
        add("gather", "Gather", true,
                Intracomm.NB_GATHER, Intracomm.MST_GATHER, Intracomm.NB1_GATHER, Intracomm.B_GATHER);
        add("scatter", "Scatter", true,
                Intracomm.NB_SCATTER, Intracomm.MST_SCATTER);
        add("gatherv", "Gatherv", true,
                Intracomm.NB_GATHERV, Intracomm.MST_GATHERV, Intracomm.NB1_GATHERV, Intracomm.B_GATHERV);
        add("scatterv", "Scatterv", true,
                Intracomm.NB_SCATTERV, Intracomm.MST_SCATTERV);
        add("allgather", "Allgather", true,
                Intracomm.NB_ALLGATHER, Intracomm.NB_BDE_ALLGATHER, Intracomm.B_BKT_ALLGATHER, Intracomm.DUPLEX_ALLGATHER, Intracomm.NB_BKT_ALLGATHER, Intracomm.BTe_ALLGATHER);
        add("allgatherv", "Allgatherv", true,
                Intracomm.NB_ALLGATHERV, Intracomm.NB_BDE_ALLGATHERV, Intracomm.B_BKT_ALLGATHERV, Intracomm.DUPLEX_ALLGATHERV, Intracomm.NB_BKT_ALLGATHERV, Intracomm.BTe_ALLGATHERV);
        add("alltoall", "Alltoall", true,
                Intracomm.NB_ALLTOALL, Intracomm.NB1_ALLTOALL, Intracomm.NB2_ALLTOALL, Intracomm.B_ALLTOALL);
        add("alltoallv", "Alltoallv", false,
                Intracomm.NB_ALLTOALLV, Intracomm.NB1_ALLTOALLV, Intracomm.NB2_ALLTOALLV, Intracomm.B_ALLTOALLV);
        add("reduce", "Reduce", true,
                Intracomm.NB_REDUCE, Intracomm.MST_REDUCE, Intracomm.B_REDUCE);
        add("allreduce", "Allreduce", true,
                Intracomm.NB_ALLREDUCE, Intracomm.B_BDE_ALLREDUCE, Intracomm.NB_BDE_ALLREDUCE, Intracomm.DUPLEX_ALLREDUCE, Intracomm.BTe_ALLREDUCE);
        add("reducescatter", "Reduce_scatter", true,
                Intracomm.DUPLEX_REDUCESCATTER, Intracomm.B_BDE_REDUCESCATTER, Intracomm.NB_BDE_REDUCESCATTER, Intracomm.B_BKT_REDUCESCATTER, Intracomm.NB_BKT_REDUCESCATTER);
        add("scan", "Scan", true,
                Intracomm.NB_SCAN, Intracomm.UN_SCAN);
        add("barrier", "Barrier", false,
                Intracomm.BTe_BARRIER, Intracomm.DUPLEX_BARRIER, Intracomm.BT_BARRIER, Intracomm.DUPLEX_BARRIER_OPT);
    }

    private static Map<String, String> loaded;

    private CollectiveConfig()
    {}

    private static void add(String prefix, String name, boolean bySize, int... algorithms)
    {
        Operation operation = new Operation(prefix, name, bySize);

        for(int algorithm : algorithms)
            operation.algorithms.add(algorithm);

        OPERATIONS.put(prefix, operation);
    }

    /** The algorithms of the operation whose keys start with the prefix (bcast, gather...). */
    static Set<Integer> algorithms(String prefix)
    {
        return Collections.unmodifiableSet(OPERATIONS.get(prefix).algorithms);
    }

    /**
     * The values of collectives.properties (the ones in the jar, with the keys that the file of the installation changes), once they
     * have been checked.
     *
     * @throws MPIErrOther a key or a value is not valid
     */
    static synchronized Map<String, String> load()
    {
        if(loaded == null)
        {
            Map<String, String> values = ConfigFile.load(CollectiveConfig.class, "collectives.properties");
            Path file = ConfigFile.installedFile("collectives.properties");

            loaded = validated(values, file != null && Files.isRegularFile(file) ? file.toString() : "collectives.properties");
        }

        return loaded;
    }

    /**
     * @param where the file that the values come from, for the message
     * @return the same values
     * @throws MPIErrOther if any key is not known or any value is not valid: every mistake is in the message
     */
    static Map<String, String> validated(Map<String, String> values, String where)
    {
        List<String> problems = new ArrayList<>();

        for(Map.Entry<String, String> entry : new TreeMap<>(values).entrySet())
        {
            String key = entry.getKey();
            String value = entry.getValue();
            String suffix = null;
            Operation operation = null;

            for(Operation candidate : OPERATIONS.values())
                if(key.startsWith(candidate.prefix) && candidate.suffixes().contains(key.substring(candidate.prefix.length())))
                {
                    operation = candidate;
                    suffix = key.substring(candidate.prefix.length());
                    break;
                }

            if(operation == null)
            {
                problems.add(unknown(key));
                continue;
            }

            Integer number = parse(value);

            if(number == null)
                problems.add(key + "=" + value + " is not an integer");
            else if(suffix.equals("Size") || suffix.equals("Proc"))
            {
                if(number < 1)
                    problems.add(key + "=" + value + " must be a positive integer");
            }
            else if(!operation.algorithms.contains(number))
                problems.add(key + "=" + value + " is not an algorithm of " + operation.name + " (they are " + join(operation.algorithms) + ")");
        }

        if(!problems.isEmpty())
            throw new MPIErrOther("Error in MPI.Init() method: collectives.properties is not valid (" + where + "): " + String.join("; ", problems));

        return values;
    }

    private static Integer parse(String value)
    {
        try
        {
            return Integer.valueOf(value.trim());
        }
        catch(NumberFormatException e)
        {
            return null;
        }
    }

    private static String unknown(String key)
    {
        // The longest name that the key starts with: alltoallv21 is about Alltoallv, not about Alltoall
        Operation best = null;

        for(Operation operation : OPERATIONS.values())
            if(key.startsWith(operation.prefix) && (best == null || operation.prefix.length() > best.prefix.length()))
                best = operation;

        if(best == null)
            return key + " is not a key of any collective operation";

        List<String> keys = new ArrayList<>();

        for(String suffix : best.suffixes())
            keys.add(best.prefix + suffix);

        return key + " is not a key of " + best.name + " (they are " + String.join(", ", keys) + ")";
    }

    private static String join(Set<Integer> numbers)
    {
        List<String> text = new ArrayList<>();

        for(int number : numbers)
            text.add(String.valueOf(number));

        return String.join(", ", text);
    }
}
