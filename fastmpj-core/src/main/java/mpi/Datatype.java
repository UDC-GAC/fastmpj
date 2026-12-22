package mpi;

/**
 * An MPI datatype: a basic type or a type derived from others, which describes the layout of the items of a message.
 */
public abstract class Datatype
{
    /** Creates a datatype. */
    public Datatype()
    {}

    /*
     *  Number of buffer elements incorporated by the datatype.
     *  Used by Status.Get_elements().
     */
    private int size;
    /*
     *  Size of a buffer element measured in bytes.
     *  Used by Status.Get_count().
     */
    private int sizeInBytes;
    private int lb;
    private int ub;
    private int extent;
    private String name;

    abstract Class<?> getDatatypeClass() throws MPIException;
    abstract Object createArray(int count) throws MPIException;
    abstract int pack(Object inbuf, int offset, int count, byte[] outbuf, int position) throws MPIException;
    abstract int unpack(byte[] inbuf, int position, Object outbuf, int offset, int count) throws MPIException;

    /* Whether a message of the type is the elements of the array from the offset, one after the other: it is sent and received in place, without a copy */
    boolean isDense()
    {
        return true;
    }

    /* The sets of displacements that the bounds of the types that are made from this one come from */
    Bounds bounds()
    {
        return Bounds.basic();
    }

    /* The basic type of the elements of the arrays that the type is used with */
    Datatype getElementType()
    {
        return this;
    }

    /* Whether an array whose elements are of this class can be the buffer of a message of the type (mpiJava 1.2 3.2): the base type fixes the class of the elements, and MPI.OBJECT takes any class that is not primitive */
    boolean accepts(Class<?> element) throws MPIException
    {
        Datatype base = this.getElementType();

        if(base == MPI.OBJECT)
            return !element.isPrimitive();

        return element == base.getDatatypeClass();
    }

    /* Copies the elements that count items of the type take from buf, from the offset, to the array into, from intoOffset. The caller has checked the bounds with checkBounds */
    void gather(Object buf, int offset, int count, Object into, int intoOffset) throws MPIException
    {
        System.arraycopy(buf, offset, into, intoOffset, count * this.Size());
    }

    /* Copies the first received elements of an array of a message to the places that the items of the type have in buf, from the offset: only for the types that are not dense */
    void scatter(Object elements, int received, Object buf, int offset, int count) throws MPIException
    {
        scatter(elements, 0, received, buf, offset, count);
    }

    /* The same for the received elements that start at from in the array */
    void scatter(Object elements, int from, int received, Object buf, int offset, int count) throws MPIException
    {
        throw new IllegalStateException("A dense datatype is received in place.");
    }

    /* Fails if count items of the type do not fit in buf from the offset: only the types that are not dense look at the positions that the items have */
    void checkBounds(Object buf, int offset, int count) throws MPIException
    {}

    /**
     * Returns the total size of the type.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_SIZE}.
     * <p>
     * Size is defined as the total number of buffer elements incorporated
     * by the data type, or equivalently as the length of the displacement
     * sequence. <em>Unlike other language bindings</em>, the size is
     * <em>not</em> measured in bytes.
     *
     * @return datatype size
     */
    public int Size() throws MPIException
    {
        return this.size;
    }

    /**
     * Returns the extent of a datatype.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_EXTENT}.
     * <p>
     * Returns the difference between upper and lower bound.
     *
     * @return datatype extent
     */
    public int Extent() throws MPIException
    {
        return this.extent;
    }

    /**
     * Find the lower bound of a datatype - the least value
     * in its displacement sequence.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_LB}.
     *
     * @return displacement of lower bound from origin
     */

    public int Lb() throws MPIException
    {
        return lb;
    }

    /**
     * Find the upper bound of a datatype - the greatest value
     * in its displacement sequence.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_UB}.
     *
     * @return displacement of upper bound from origin
     */
    public int Ub() throws MPIException
    {
        return ub;
    }

    /**
     * Commit a derived datatype.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_COMMIT}.
     */
    public void Commit() throws MPIException
    {}

    /**
     * Destructor.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_FREE}.
     */
    // finalize() is part of the mpiJava 1.2 API, so it stays although it is deprecated in Java
    @Override
    @SuppressWarnings("deprecation")
    public void finalize() throws MPIException
    {
        this.name = null;
    }

    /**
     * Set datatype name.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_SET_NAME}.
     *
     * @param name Name of the datatype
     */
    public void Set_name(String name) throws MPIException
    {
        this.name = name;
    }

    /**
     * Get the print name for a datatype.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_GET_NAME}.
     *
     * @return Name of the datatype
     */
    public String Get_name() throws MPIException
    {
        return this.name;
    }

    /**
     * Construct new datatype representing replication of old datatype into
     * contiguous locations.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_CONTIGUOUS}.
     * <p>
     * The base type of the new datatype is the same as the base type of
     * {@code oldtype}.
     *
     * @param count replication count
     * @param oldtype old datatype
     * @return new datatype
     */
    public static Datatype Contiguous(int count, Datatype oldtype) throws MPIException
    {
        if(count < 0)
            throw new MPIErrCount("Error in Datatype.Contiguous() method: count argument must be >=0.");

        if(oldtype == null)
            throw new MPIErrType("Error in Datatype.Contiguous() method: the old datatype is null.");

        if(!oldtype.isDense() || oldtype.bounds().hasMarkers())
        {
            long[] positions = new long[count];

            for(int i = 0; i < count; i++)
                positions[i] = (long) i * oldtype.Extent();

            return MappedDatatype.place(oldtype, positions);
        }

        return new Contiguous(count,oldtype);
    }

    /**
     * Construct new datatype representing replication of old datatype into
     * locations that consist of equally spaced blocks.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_VECTOR}.
     * <p>
     * The base type of the new datatype is the same as the base type of
     * {@code oldtype}.
     *
     * @param count number of blocks
     * @param blocklength number of elements in each block
     * @param stride number of elements between start of each block
     * @param oldtype old datatype
     * @return new datatype
     */
    public static Datatype Vector(int count,
            int blocklength,
            int stride,
            Datatype oldtype) throws MPIException
    {
        checkCount("Vector", count, blocklength);
        MappedDatatype.checkOld(oldtype);

        int extent = oldtype.Extent();
        long[] positions = new long[blocks("Vector", count, blocklength)];

        for(int i = 0; i < count; i++)
            for(int j = 0; j < blocklength; j++)
                positions[i * blocklength + j] = ((long) i * stride + j) * extent;

        return MappedDatatype.place(oldtype, positions);
    }

    /**
     * Identical to {@code Vector} except that the stride is expressed
     * directly in terms of the buffer index, rather than the units of
     * the old type.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_HVECTOR}.
     * <p>
     * <em>Unlike other language bindings</em>, the value of {@code stride}
     * is <em>not</em> measured in bytes.
     *
     * @param count number of blocks
     * @param blocklength number of elements in each block
     * @param stride number of elements between start of each block
     * @param oldtype old datatype
     * @return new datatype
     */

    public static Datatype Hvector(int count,
            int blocklength,
            int stride,
            Datatype oldtype) throws MPIException
    {
        checkCount("Hvector", count, blocklength);
        MappedDatatype.checkOld(oldtype);

        int extent = oldtype.Extent();
        long[] positions = new long[blocks("Hvector", count, blocklength)];

        for(int i = 0; i < count; i++)
            for(int j = 0; j < blocklength; j++)
                positions[i * blocklength + j] = (long) i * stride + (long) j * extent;

        return MappedDatatype.place(oldtype, positions);
    }

    /**
     * Construct new datatype representing replication of the old datatype into
     * a sequence of blocks where each block can contain a different number
     * of copies and have a different displacement.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_INDEXED}.
     * <p>
     * The number of blocks is taken to be size of the
     * {@code array_of_blocklengths} argument.  The second argument,
     * {@code array_of_displacements}, should be the same size.
     * The base type of the new datatype is the same as the base type of
     * {@code oldtype}.
     *
     * @param array_of_blocklengths number of elements per block
     * @param array_of_displacements displacement of each block in units of old type
     * @param oldtype old datatype
     * @return new datatype
     */

    public static Datatype Indexed(int[] array_of_blocklengths,
            int[] array_of_displacements,
            Datatype oldtype) throws MPIException
    {
        checkBlocks("Indexed", array_of_blocklengths, array_of_displacements);
        MappedDatatype.checkOld(oldtype);

        int extent = oldtype.Extent();
        long[] positions = new long[blocks("Indexed", array_of_blocklengths)];
        int next = 0;

        for(int i = 0; i < array_of_blocklengths.length; i++)
            for(int j = 0; j < array_of_blocklengths[i]; j++)
                positions[next++] = ((long) array_of_displacements[i] + j) * extent;

        return MappedDatatype.place(oldtype, positions);
    }

    /**
     * Identical to {@code Indexed} except that the displacements are
     * expressed directly in terms of the buffer index, rather than the
     * units of the old type.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_HINDEXED}.
     * <p>
     * <em>Unlike other language bindings</em>, the values in
     * {@code array_of_displacements} are <em>not</em> measured in bytes.
     *
     * @param array_of_blocklengths number of elements per block
     * @param array_of_displacements displacement in buffer for each block
     * @param oldtype old datatype
     * @return new datatype
     */

    public static Datatype Hindexed(int[] array_of_blocklengths,
            int[] array_of_displacements,
            Datatype oldtype) throws MPIException
    {
        checkBlocks("Hindexed", array_of_blocklengths, array_of_displacements);
        MappedDatatype.checkOld(oldtype);

        int extent = oldtype.Extent();
        long[] positions = new long[blocks("Hindexed", array_of_blocklengths)];
        int next = 0;

        for(int i = 0; i < array_of_blocklengths.length; i++)
            for(int j = 0; j < array_of_blocklengths[i]; j++)
                positions[next++] = (long) array_of_displacements[i] + (long) j * extent;

        return MappedDatatype.place(oldtype, positions);
    }

    /**
     * The most general type constructor.
     * <p>
     * Java binding of the MPI operation {@code MPI_TYPE_STRUCT}.
     * <p>
     * The number of blocks is taken to be size of the
     * {@code array_of_blocklengths} argument.  The second and third
     * arguments, {@code array_of_displacements}, and {@code array_of_types},
     * should be the same size.
     * <em>Unlike other language bindings</em>, the values in
     * {@code array_of_displacements} are <em>not</em> measured in bytes.
     * All elements of {@code array_of_types} with definite base types
     * <em>must have the same base type</em>: this will be the base
     * type of new datatype.
     * <p>
     * An element of {@code array_of_types} that is {@code MPI.LB} or {@code MPI.UB} adds no
     * displacement to the sequence: it only changes the lower or the upper bound, and so the extent.
     * A type that has no element with a definite base type (only markers, or no blocks) has no
     * base type, and it can only be used to ask for its bounds and to make other types.
     *
     * @param array_of_blocklengths number of elements per block
     * @param array_of_displacements displacement in buffer for each block
     * @param array_of_types type of elements in each block
     * @return new datatype
     */
    public static Datatype Struct(int[] array_of_blocklengths,
            int[] array_of_displacements,
            Datatype[] array_of_types) throws MPIException
    {
        checkBlocks("Struct", array_of_blocklengths, array_of_displacements);

        if(array_of_types == null)
            throw new MPIErrArg("Error in Datatype.Struct() method: the array of types cannot be null.");

        if(array_of_types.length != array_of_blocklengths.length)
            throw new MPIErrArg("Error in Datatype.Struct() method: the arrays of block lengths ("+array_of_blocklengths.length+") and types ("+array_of_types.length+") must have the same length.");

        return MappedDatatype.struct(array_of_blocklengths, array_of_displacements, array_of_types);
    }

    private static void checkCount(String constructor, int count, int blocklength) throws MPIException
    {
        if(count < 0)
            throw new MPIErrCount("Error in Datatype."+constructor+"() method: count argument must be >=0.");

        if(blocklength < 0)
            throw new MPIErrArg("Error in Datatype."+constructor+"() method: blocklength argument must be >=0.");
    }

    private static void checkBlocks(String constructor, int[] blocklengths, int[] displacements) throws MPIException
    {
        if(blocklengths == null || displacements == null)
            throw new MPIErrArg("Error in Datatype."+constructor+"() method: the arrays of block lengths and displacements cannot be null.");

        if(blocklengths.length != displacements.length)
            throw new MPIErrArg("Error in Datatype."+constructor+"() method: the arrays of block lengths ("+blocklengths.length+") and displacements ("+displacements.length+") must have the same length.");

        for(int length : blocklengths)
            if(length < 0)
                throw new MPIErrArg("Error in Datatype."+constructor+"() method: block lengths must be >=0.");
    }

    /* The number of copies of the old type that the blocks have, if the array that holds them can exist */
    private static int blocks(String constructor, int count, int blocklength) throws MPIException
    {
        long total = (long) count * blocklength;

        if(total > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("Error in Datatype."+constructor+"() method: too many elements: "+total+".");

        return (int) total;
    }

    private static int blocks(String constructor, int[] blocklengths) throws MPIException
    {
        long total = 0;

        for(int length : blocklengths)
            total += length;

        if(total > Integer.MAX_VALUE - 8)
            throw new MPIErrCount("Error in Datatype."+constructor+"() method: too many elements: "+total+".");

        return (int) total;
    }

    int packedSize(int count) throws MPIException
    {
        return this.getSizeInBytes()*count;
    }

    /******************************** GETTER/SETTERS *****************************************/


    void setSize(int size)
    {
        this.size = size;
    }

    void setSizeInBytes(int size)
    {
        this.sizeInBytes = size;
    }

    int getSizeInBytes()
    {
        return this.sizeInBytes;
    }

    void setExtent(int extent)
    {
        this.extent = extent;
    }

    int getUb()
    {
        return ub;
    }

    void setUb(int ub)
    {
        this.ub = ub;
    }

    int getLb()
    {
        return lb;
    }

    void setLb(int lb)
    {
        this.lb = lb;
    }

    String getName()
    {
        return name;
    }

    void setName(String name)
    {
        this.name = name;
    }

}
