package es.udc.gac.fastmpj.xxdev.mpidev;

import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * The tags that mpidev asks of the MPI, apart from the ones of the messages of the program. A context is a communicator of the MPI that is created with
 * {@code MPI_Comm_create_group}, which takes the number of the context as its tag, and a tag above {@code MPI_TAG_UB} is an error ({@code MPI_ERR_TAG}).
 * That limit is 2147483647 in Open MPI with its PML ob1 but 8388607 with UCX, which is the PML that Open MPI chooses on an InfiniBand network, and the
 * standard guarantees 32767 only.
 */
final class MPITags
{
    private MPITags()
    {}

    /**
     * The distance between the context of a message of objects and the context of its size (they have to be different, so that a receive for any tag of
     * one cannot take the other one): half of the tags that the MPI accepts, rounded down to a power of two, so that the contexts of the communicators,
     * which start at 2000 and go up by 2 with each one that is created, are far below it and so is the context of their sizes below the limit.
     */
    static int auxContext(int tagUpperBound)
    {
        return (int) Long.highestOneBit(((long) tagUpperBound + 1) / 2);
    }

    /** A context from which the one of the sizes would not be a tag that the MPI accepts is refused here, saying why, and not by the MPI. */
    static void requireRoom(int context, int auxContext, int tagUpperBound)
    {
        if(context >= auxContext)
            throw new XxDevException("mpidev: no more communicators can be created, the context " + context + " would need a tag above " + auxContext
                    + " for the size of its messages of objects, and this MPI accepts tags up to " + tagUpperBound + " (MPI_TAG_UB)");
    }
}
