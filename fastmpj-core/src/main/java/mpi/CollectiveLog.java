package mpi;

import java.lang.System.Logger.Level;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the collectives say about the algorithm that they run, which is what a bug report and the tuning of
 * collectives.properties need. DEBUG says it once for each collective, algorithm and size of the communicator, with the
 * arguments of the first call; TRACE says every call.
 */
final class CollectiveLog
{
    private static final System.Logger LOG = System.getLogger(CollectiveLog.class.getName());

    // The (collective, algorithm, size of the communicator) that DEBUG has already said
    private static final Set<Long> said = ConcurrentHashMap.newKeySet();

    private CollectiveLog()
    {}

    /**
     * To be called by a collective once it knows the algorithm that it runs, which is not always the one that
     * selectAlgorithm gave (a few have a fallback).
     *
     * @param count the number that the selection used: the count of the call, the mean of the counts of a v-collective, or 0
     */
    static void selected(int algTag, int option, int commRank, int commSize, int count)
    {
        // Not a guard of the message (the Supplier does that): while the log is off this is all that a collective pays, with
        // no look at the set. The TRACE level is a part of DEBUG in every logger that FastMPJ is run with
        if(!LOG.isLoggable(Level.DEBUG))
            return;

        long key = ((long) algTag << 48) | ((long) (option & 0xFFFF) << 32) | (commSize & 0xFFFFFFFFL);

        if(said.add(key))
            LOG.log(Level.DEBUG, () -> describe("Collective algorithm selected", algTag, option, commRank, commSize, count));

        LOG.log(Level.TRACE, () -> describe("Collective call", algTag, option, commRank, commSize, count));
    }

    private static String describe(String event, int algTag, int option, int commRank, int commSize, int count)
    {
        return event + ": operation=" + operationName(algTag) + ", algorithm=" + algorithmName(algTag, option) + ", commRank=" + commRank
                + ", commSize=" + commSize + ", count=" + count;
    }

    static String operationName(int algTag)
    {
        switch(algTag)
        {
            case Intracomm.BARRIER_TAG:
                return "Barrier";
            case Intracomm.BCAST_TAG:
                return "Bcast";
            case Intracomm.GATHER_TAG:
                return "Gather";
            case Intracomm.GATHERV_TAG:
                return "Gatherv";
            case Intracomm.SCATTER_TAG:
                return "Scatter";
            case Intracomm.SCATTERV_TAG:
                return "Scatterv";
            case Intracomm.ALLGATHER_TAG:
                return "Allgather";
            case Intracomm.ALLGATHERV_TAG:
                return "Allgatherv";
            case Intracomm.ALLTOALL_TAG:
                return "Alltoall";
            case Intracomm.ALLTOALLV_TAG:
                return "Alltoallv";
            case Intracomm.REDUCE_TAG:
                return "Reduce";
            case Intracomm.ALLREDUCE_TAG:
                return "Allreduce";
            case Intracomm.REDUCE_SCATTER_TAG:
                return "Reduce_scatter";
            case Intracomm.SCAN_TAG:
                return "Scan";
            default:
                return "unknown (" + algTag + ")";
        }
    }

    /**
     * The name of the algorithm that the dispatcher of the collective runs for the option. A value that it does not know
     * runs the default of the dispatcher, so the name is the default's: keep them in step with the {@code if} chains of
     * Intracomm.
     */
    static String algorithmName(int algTag, int option)
    {
        switch(algTag)
        {
            case Intracomm.BARRIER_TAG:
                switch(option)
                {
                    case Intracomm.DUPLEX_BARRIER:
                        return "Duplex Barrier (Gather+Bcast)";
                    case Intracomm.BT_BARRIER:
                        return "BT Barrier";
                    case Intracomm.BTe_BARRIER:
                        return "BT (Exotic) Barrier";
                    default:
                        return "Duplex Barrier OPT";
                }
            case Intracomm.BCAST_TAG:
                switch(option)
                {
                    case Intracomm.NB_BCAST:
                        return "Non-Blocking FT Bcast";
                    case Intracomm.B_BCAST:
                        return "Blocking FT Bcast";
                    case Intracomm.DUP_BCAST:
                        return "Duplex (Scatter+Allgather) Bcast";
                    case Intracomm.FaT_BCAST:
                        return "FaT Bcast";
                    default:
                        return "MST Bcast";
                }
            case Intracomm.GATHER_TAG:
                switch(option)
                {
                    case Intracomm.MST_GATHER:
                        return "MST Gather";
                    case Intracomm.NB1_GATHER:
                        return "Non-Blocking 1 FT Gather";
                    case Intracomm.B_GATHER:
                        return "Blocking FT Gather";
                    default:
                        return "Non-Blocking FT Gather";
                }
            case Intracomm.GATHERV_TAG:
                switch(option)
                {
                    case Intracomm.MST_GATHERV:
                        return "MST Gatherv";
                    case Intracomm.NB1_GATHERV:
                        return "Non-Blocking 1 FT Gatherv";
                    case Intracomm.B_GATHERV:
                        return "Blocking FT Gatherv";
                    default:
                        return "Non-Blocking FT Gatherv";
                }
            case Intracomm.SCATTER_TAG:
                return option == Intracomm.MST_SCATTER ? "MST Scatter" : "Non-Blocking FT Scatter";
            case Intracomm.SCATTERV_TAG:
                return option == Intracomm.MST_SCATTERV ? "MST Scatterv" : "Non-Blocking FT Scatterv";
            case Intracomm.ALLGATHER_TAG:
                switch(option)
                {
                    case Intracomm.NB_BDE_ALLGATHER:
                        return "Non-Blocking BDE Allgather";
                    case Intracomm.B_BKT_ALLGATHER:
                        return "Blocking BKT Allgather";
                    case Intracomm.DUPLEX_ALLGATHER:
                        return "Duplex Allgather";
                    case Intracomm.NB_BKT_ALLGATHER:
                        return "Non-Blocking BKT Allgather";
                    case Intracomm.BTe_ALLGATHER:
                        return "BT (Exotic) Allgather";
                    default:
                        return "Non-Blocking FT Allgather";
                }
            case Intracomm.ALLGATHERV_TAG:
                switch(option)
                {
                    case Intracomm.NB_BDE_ALLGATHERV:
                        return "Non-Blocking BDE Allgatherv";
                    case Intracomm.B_BKT_ALLGATHERV:
                        return "Blocking BKT Allgatherv";
                    case Intracomm.DUPLEX_ALLGATHERV:
                        return "Duplex Allgatherv";
                    case Intracomm.NB_BKT_ALLGATHERV:
                        return "Non-Blocking BKT Allgatherv";
                    case Intracomm.BTe_ALLGATHERV:
                        return "BT (Exotic) Allgatherv";
                    default:
                        return "Non-Blocking FT Allgatherv";
                }
            case Intracomm.ALLTOALL_TAG:
                switch(option)
                {
                    case Intracomm.NB2_ALLTOALL:
                        return "Non-Blocking 2 FT Alltoall";
                    case Intracomm.B_ALLTOALL:
                        return "Blocking FT Alltoall";
                    case Intracomm.NB_ALLTOALL:
                        return "Non-Blocking FT Alltoall";
                    default:
                        return "Non-Blocking 1 FT Alltoall";
                }
            case Intracomm.ALLTOALLV_TAG:
                switch(option)
                {
                    case Intracomm.NB2_ALLTOALLV:
                        return "Non-Blocking 2 FT Alltoallv";
                    case Intracomm.B_ALLTOALLV:
                        return "Blocking FT Alltoallv";
                    case Intracomm.NB_ALLTOALLV:
                        return "Non-Blocking FT Alltoallv";
                    default:
                        return "Non-Blocking 1 FT Alltoallv";
                }
            case Intracomm.REDUCE_TAG:
                switch(option)
                {
                    case Intracomm.MST_REDUCE:
                        return "MST Reduce";
                    case Intracomm.B_REDUCE:
                        return "Blocking FT Reduce";
                    default:
                        return "Non-Blocking FT Reduce";
                }
            case Intracomm.ALLREDUCE_TAG:
                switch(option)
                {
                    case Intracomm.B_BDE_ALLREDUCE:
                        return "Blocking BDE Allreduce";
                    case Intracomm.NB_BDE_ALLREDUCE:
                        return "Non-Blocking BDE Allreduce";
                    case Intracomm.DUPLEX_ALLREDUCE:
                        return "Duplex Allreduce";
                    case Intracomm.BTe_ALLREDUCE:
                        return "BT (Exotic) Allreduce";
                    default:
                        return "Non-Blocking FT Allreduce";
                }
            case Intracomm.REDUCE_SCATTER_TAG:
                switch(option)
                {
                    case Intracomm.B_BDE_REDUCESCATTER:
                        return "Blocking BDE ReduceScatter";
                    case Intracomm.NB_BDE_REDUCESCATTER:
                        return "Non-Blocking BDE ReduceScatter";
                    case Intracomm.B_BKT_REDUCESCATTER:
                        return "Blocking BKT ReduceScatter";
                    case Intracomm.NB_BKT_REDUCESCATTER:
                        return "Non-Blocking BKT ReduceScatter";
                    default:
                        return "Duplex ReduceScatter";
                }
            case Intracomm.SCAN_TAG:
                return option == Intracomm.UN_SCAN ? "OneToOne Scan" : "Non-Blocking FT Scan";
            default:
                return "unknown (" + option + ")";
        }
    }
}
