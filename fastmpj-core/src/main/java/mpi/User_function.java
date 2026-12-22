package mpi;

/**
 * A function that a user-defined {@link Op} applies to combine the items of a reduction.
 */
public abstract class User_function
{
    /** Creates a user function. */
    public User_function()
    {}

    /**
     * User-defined function for a new {@code Op}.
     * <p>
     * Java equivalent of the MPI {@code USER_FUNCTION}.
     * <p>
     * With a derived {@code datatype} the arrays hold {@code count} items laid out
     * as the datatype has them (the elements at its displacements, one extent
     * apart): the function combines whole items. With {@code MPI.OBJECT}, or a
     * derived datatype of it, the arrays are of type {@code Object[]}.
     *
     * @param invec array of values to combine with {@code inoutvec} elements
     * @param inoffset initial offset in {@code invec}
     * @param inoutvec in-out array of accumulator locations
     * @param inoutoffset initial offset in {@code inoutvec}
     * @param count number of items in arrays
     * @param datatype type of each item
     */
    public abstract void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset,
            int count, Datatype datatype) throws MPIException;
}
