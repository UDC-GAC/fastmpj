package mpi;

import java.lang.reflect.Array;

/**
 * The function of the user as a reduction of a derived type that is not a block of elements needs it (MPI-1.3 4.9.4): what it combines is a whole item, and it gets the type of the
 * reduction and arrays that hold the items as the type lays them out. The algorithms of the reductions move the items of such a type packed one after another, so each combination puts
 * the two operands where the type has them, calls the function and takes the result back.
 */
final class LayoutFunction extends User_function
{
    private final User_function function;
    private final MappedDatatype type;

    LayoutFunction(User_function function, MappedDatatype type)
    {
        this.function = function;
        this.type = type;
    }

    @Override
    public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype packed) throws MPIException
    {
        int shift = Math.max(0, -type.minDisplacement());
        long length = count == 0 ? 0 : (long) shift + (long) (count - 1) * type.Extent() + type.maxDisplacement() + 1;

        if(length > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("The items of the reduction do not fit in an array: " + length + " elements.");

        Object in = Array.newInstance(invec.getClass().getComponentType(), (int) length);
        Object inout = Array.newInstance(inoutvec.getClass().getComponentType(), (int) length);
        int elements = count * type.Size();

        type.scatter(invec, inoffset, elements, in, shift, count);
        type.scatter(inoutvec, inoutoffset, elements, inout, shift, count);
        function.Call(in, shift, inout, shift, count, type);
        type.gather(inout, shift, count, inoutvec, inoutoffset);
    }
}
