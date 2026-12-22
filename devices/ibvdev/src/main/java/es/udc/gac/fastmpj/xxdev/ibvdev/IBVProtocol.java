package es.udc.gac.fastmpj.xxdev.ibvdev;

/**
 * Which protocol IBVX sends a message with. It is the rule of IBV_Isend (native/ibvx/src/ibvx.c): a message of up to the rendezvous threshold, the limit
 * included, is eager, and above it goes with the rendezvous protocol. It is kept apart from {@link IBVDevice}, which loads the native library when it is
 * initialized, so that the rule can be tested without it.
 */
final class IBVProtocol
{
    private IBVProtocol()
    {
    }

    /**
     * @param bytes size of the data of the message
     * @param threshold rendezvous threshold that IBVX uses (see {@link IBVDevice#RNDV_THRESHOLD_MIN})
     * @return {@code true} if a send of that size to another process is eager
     */
    static boolean isEager(int bytes, int threshold)
    {
        return bytes <= threshold;
    }
}
