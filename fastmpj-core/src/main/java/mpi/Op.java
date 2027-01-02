package mpi;

/**
 * A reduction operation, predefined (such as {@link MPI#SUM}) or created from a {@link User_function}.
 */
public class Op
{
    private User_function function;
    private boolean commute;

    Op(boolean commute)
    {
        this.function = null;
        this.commute = commute;
    }

    /**
     * Bind a user-defined global reduction operation to an {@code Op} object.
     * <p>
     * Java binding of the MPI operation {@code MPI_OP_CREATE}.
     * <p>
     * To define a new operation, the programmer should define a concrete subclass
     * of {@code User_function}, implementing the {@code Call} method, then pass an
     * object from this class to the {@code Op} constructor.
     *
     * @param function user defined function
     * @param commute {@code true} if commutative, {@code false} otherwise
     */
    public Op(User_function function, boolean commute) throws MPIException
    {
        this.function = function;
        this.commute = commute;
    }

    /**
     * Frees a user-defined reduction operation.
     * <p>
     * Java binding of the MPI operation {@code MPI_OP_FREE}.
     */
    // finalize() is part of the mpiJava 1.2 API, so it stays although it is deprecated in Java
    @Override
    @SuppressWarnings("deprecation")
    public void finalize() throws MPIException
    {
        this.function = null;
    }

    /* True if the order in which the contributions are combined does not matter (the predefined operations and the user ones created as commutative) */
    boolean commutes()
    {
        return commute;
    }

    /* The function of the user, or null for a predefined operation */
    User_function userFunction()
    {
        return function;
    }

    /*
     * Leaves in outbuf the combination of the items of both buffers. Most of the predefined operations have a loop with only one index for two equal offsets,
     * the usual case, because the JIT compiler does not use vector instructions if each array has its own offset. MAX and MIN do not use Math.max and Math.min
     * with float and double, because the result would change with NaN and -0.0
     */
    void perform(Object inbuf, int inoffset, Object outbuf, int outoffset,
            int count, Datatype datatype)
    {
        this.function.Call(inbuf, inoffset, outbuf, outoffset, count, datatype);
    }
}
