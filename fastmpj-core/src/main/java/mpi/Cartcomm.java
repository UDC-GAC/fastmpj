package mpi;

import es.udc.gac.fastmpj.xxdev.Device;

/** An intracommunicator whose processes are laid out in a Cartesian grid (a virtual topology). */
public class Cartcomm extends Intracomm
{
    private CartParms cartParms = null;

    /* The result of Create_cart for a process that is not in the grid: MPI.COMM_NULL, as an object that answers Is_null */
    Cartcomm()
    {
        super();
    }

    Cartcomm(int[] dims, boolean[] periods, boolean reorder, Device device, Group group, int context)
    {
        super(device, new Group(group), context);
        this.cartParms = new CartParms(dims, periods);
        this.cartParms.setCoords(Coords(group.Rank()));
    }

    @Override
    public Object clone()
    {
        checkComm("clone");
        return this.Create_cart(this.cartParms.getDims(), this.cartParms.getPeriods(), false);
    }

    /**
       * Select a balanced distribution of processes per coordinate direction.
       * <p>
       * Java binding of the MPI operation {@code MPI_DIMS_CREATE}.
       * <p>
       * The number of dimensions is taken to be size of the {@code dims} argument. The
       * caller may further constrain the operation of this method by specifying elements
       * of array dims. If dims[i] is set to a positive number, this method will not modify
       * the number of nodes in dimension i; only those entries where dims[i] = 0 are
       * modified by the call. Negative input values of dims[i] are erroneous. For dims[i]
       * set by the call, dims[i] will be ordered in non-increasing order. Note that
       * {@code dims} is an <em>inout</em> parameter.
       *
       * @param nnodes number of nodes in a grid
       * @param dims array specifying the number of nodes in each dimension
       */
    public static void Dims_create(int nnodes, int[] dims) throws MPIException
    {
        if(dims == null)
            throw new MPIErrDims("Error in Cartcomm.Dims_create() method: dims array is null.");

        int freeProcs = nnodes;
        int freeDims = 0;

        if(dims.length == 0)
            throw new MPIErrDims("Error in Cartcomm.Dims_create() method: the number of dimensions is 0.");

        /* Get number of free-to-be-assigned processes and number of free dimensions */
        for (int i=0;i<dims.length;i++)
        {
            if(dims[i] < 0)
                throw new MPIErrDims("Error in Cartcomm.Dims_create() method: dims["+i+"]="+dims[i]+" is less than 0.");

            if(dims[i] == 0)
                freeDims++;
            else if(freeProcs % dims[i] != 0)
                throw new MPIErrDims("Error in Cartcomm.Dims_create() method: invalid topology dimension.");
            else
                freeProcs /= dims[i];
        }

        if(freeDims == 0)
        {
            /* All dimensions were set by the user */
            if(freeProcs != 1)
                throw new MPIErrDims("Error in Cartcomm.Dims_create() method: invalid topology dimension.");

            return;
        }

        if(freeProcs < 1)
            throw new MPIErrDims("Error in Cartcomm.Dims_create() method: invalid topology dimension.");

        int[] balanced = balanced(freeProcs, freeDims);
        int next = 0;

        for (int i=0;i<dims.length;i++)
        {
            if(dims[i] == 0)
                dims[i] = balanced[next++];
        }
    }

    /* The numbers, in non-increasing order, that multiply to nodes and are the closest to each other: the difference between the largest and the smallest is the least */
    private static int[] balanced(int nodes, int parts)
    {
        int[] best = new int[parts];

        search(nodes, 0, nodes, new int[parts], best);

        return best;
    }

    private static void search(int left, int at, int max, int[] current, int[] best)
    {
        int parts = current.length;

        if(at == parts-1)
        {
            if(left > max)
                return;

            current[at] = left;

            if(best[0] == 0 || current[0] - left < best[0] - best[parts-1] || (current[0] - left == best[0] - best[parts-1] && current[0] < best[0]))
                System.arraycopy(current, 0, best, 0, parts);

            return;
        }

        for(int d = Math.min(left, max); d >= 1; d--)
        {
            /* The numbers do not grow, so the first one cannot be less than the root of what is left */
            if(left % d != 0 || Math.pow(d, parts-at) < left)
                continue;

            current[at] = d;
            search(left / d, at+1, d, current, best);
        }
    }

    /**
     * Returns Cartesian topology information.
     * <p>
     * Java binding of the MPI operations {@code MPI_CARTDIM_GET} and
     * {@code MPI_CART_GET}.
     * <p>
     * The number of dimensions can be obtained from the size of (eg)
     * {@code dims} field of the returned object.
     *
     * @return object containing dimensions, periods and local coordinates
     */
    public CartParms Get() throws MPIException
    {
        checkComm("Get");
        CartParms copy = new CartParms(this.cartParms.getDims(), this.cartParms.getPeriods());

        copy.setCoords(this.cartParms.getCoords().clone());

        return copy;
    }

    /**
     * Translate logical process coordinates to process rank.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_RANK}.
     *
     * @param coords Cartesian coordinates of a process
     * @return rank of the specified process
     */
    public int Rank(int[] coords) throws MPIException
    {
        checkComm("Rank");
        if(coords == null)
            throw error(new MPIErrArg("Error in Cartcomm.Rank() method: coords array is null."));

        int factor = 1;
        int rank = 0;
        int[] dims = cartParms.getDims();

        if(coords.length != dims.length)
            throw error(new MPIErrArg("Error in Cartcomm.Rank() method: coords has <"+coords.length+"> elements and the grid has <"+dims.length+"> dimensions."));

        int i = dims.length - 1;
        int c = i;
        int ord = 0;
        int dim = 0;

        for (; i >= 0; --i, --c)
        {
            dim = (dims[i] > 0) ? dims[i] : - (dims[i]);
            ord = coords[c];

            if ((ord < 0) || (ord >= dim))
            {
                if(!cartParms.getPeriods()[i])
                    throw error(new MPIErrArg("Error in Cartcomm.Rank() method: coords["+c+"]="+ord+" is out of the range [0-"+(dim-1)+"] of a dimension that is not periodic."));

                ord %= dim;

                if (ord < 0)
                    ord += dim;
            }
            rank += factor * ord;
            factor *= dim;
        }
        return rank;
    }

    /**
     * Translate process rank to logical process coordinates.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_COORDS}.
     *
     * @param rank rank of a process
     * @return Cartesian coordinates of the specified process
     */
    public int[] Coords(int rank) throws MPIException
    {
        checkComm("Coords");
        if(rank < 0 || rank >= this.getGroup().Size())
            throw error(new MPIErrRank("Error in Cartcomm.Coords() method: rank <"+rank+"> is not in the range [0-"+(this.getGroup().Size()-1)+"]."));

        int remprocs = this.getGroup().Size();
        int[] dims = cartParms.getDims();
        int[] coords = new int[dims.length];

        for (int i = 0; i < dims.length; ++i)
        {
            remprocs /= dims[i];
            coords[i] = rank / remprocs;
            rank %= remprocs;
        }
        return coords;
    }

    /**
     * Compute source and destination ranks for "shift" communication.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_SHIFT}.
     * <p>
     * The {@code direction} argument indicates the dimension of the shift, i.e.,
     * the coordinate which value is modified by the shift. Depending on the periodicity
     * of the cartesian group in the specified coordinate direction, Shift provides the
     * identifiers for a circular or an end-off shift. In the case of an end-off shift,
     * the value MPI.PROC_NULL may be returned in the fields rankSource or rankDest of
     * the returned ShiftParms object, indicating that the source or the destination for
     * the shift is out of range.
     *
     * @param direction coordinate dimension of shift
     * @param disp displacement
     * @return object containing ranks of source and destination processes
     */
    public ShiftParms Shift(int direction, int disp) throws MPIException
    {
        checkComm("Shift");
        if(direction < 0 || direction >= cartParms.getDims().length)
            throw error(new MPIErrDims("Error in Cartcomm.Shift() method: direction <"+direction+"> is not in the range [0-"+(cartParms.getDims().length-1)+"]."));

        ShiftParms sParms = new ShiftParms();
        int ord = this.Group().Rank();
        int rank_src = 0;
        int rank_dst = 0;

        if (disp == 0)
        {
            rank_src = ord;
            rank_dst = ord;
            sParms.setRankSource(rank_src);
            sParms.setRankDest(rank_dst);

            return sParms;
        }

        boolean periodic = cartParms.getPeriods()[direction];
        int[] dims = cartParms.getDims();
        int[] coords = cartParms.getCoords().clone();
        int saved_position = coords[direction];

        /* The destination is disp positions on and the source disp positions back; a position that is out of the grid is
         * brought back into it if the dimension is periodic, whatever the displacement, and is MPI.PROC_NULL if not */
        coords[direction] = shifted(saved_position + disp, dims[direction], periodic);
        rank_dst = coords[direction] < 0 ? MPI.PROC_NULL : Rank(coords);

        coords[direction] = shifted(saved_position - disp, dims[direction], periodic);
        rank_src = coords[direction] < 0 ? MPI.PROC_NULL : Rank(coords);

        sParms.setRankSource(rank_src);
        sParms.setRankDest(rank_dst);

        return sParms;
    }

    /**
     * Partition Cartesian communicator into subgroups of lower dimension.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_SUB}.
     * <p>
     * This method can be used to partition the communicator group into subgroups
     * that form lower-dimensional cartesian subgrids, and to build for each
     * subgroup a communicator with the associated subgrid cartesian topology.
     *
     * @param remainDims by dimension, {@code true} if dimension is to be kept, {@code false} otherwise
     * @return communicator containing subgrid including this process
     */
    public Cartcomm Sub(boolean[] remainDims) throws MPIException
    {
        checkComm("Sub");
        if(remainDims == null)
            throw error(new MPIErrDims("Error in Cartcomm.Sub() method: remainDims array is null."));

        if(remainDims.length != cartParms.getDims().length)
            throw error(new MPIErrDims("Error in Cartcomm.Sub() method: remainDims has <"+remainDims.length+"> elements and the grid has <"+cartParms.getDims().length+"> dimensions."));

        int color = 0;
        int key = 0;
        int keyfactor = 1;
        int colfactor = 1;
        int ndim = 0;
        int dim = 0;
        int allfalse = 0;
        int[] dims = cartParms.getDims();
        int[] coords = cartParms.getCoords();
        boolean[] periods = cartParms.getPeriods();
        int i = dims.length - 1;

        for (; i >= 0; --i)
        {
            dim = dims[i];

            if (remainDims[i] == false)
            {
                color += colfactor * coords[i];
                colfactor *= dim;
            }
            else
            {
                ++ndim;
                key += keyfactor * (coords[i]);
                keyfactor *= dim;
            }
        }

        if (ndim == 0)
        {
            color = this.Group().Rank();
            ndim = 1;
            allfalse = 1;
        }

        /* Split the communicator */
        Intracomm newcomm = this.Split(color, key);

        if (newcomm != MPI.COMM_NULL)
        {
            int[] ndimsArray = new int[ndim];
            boolean[] nperiods = new boolean[ndim];
            int index = 0;

            if(allfalse == 1 )
                ndimsArray[0] = 1;
            else
            {
                for (int l = 0; l < dims.length; l++)
                {
                    if (remainDims[l] == true)
                    {
                        ndimsArray[index] = dims[l];
                        nperiods[index] = periods[l];
                        index++;
                    }
                }
            }
            return newcomm.Create_cart(ndimsArray, nperiods, false);
        }
        return new Cartcomm();
    }

    /**
     * Compute an optimal placement.
     * <p>
     * Java binding of the MPI operation {@code MPI_CART_MAP}.
     * <p>
     * The number of dimensions is taken to be size of the {@code dims} argument.
     *
     * @param dims the number of processes in each dimension
     * @param periods {@code true} if grid is periodic, {@code false} if not, in each dimension
     * @return reordered rank of calling process
     */
    public int Map(int[] dims, boolean[] periods) throws MPIException
    {
        checkComm("Map");
        if(dims == null)
            throw error(new MPIErrArg("Error in Cartcomm.Map() method: dims array is null."));

        if(periods == null)
            throw error(new MPIErrArg("Error in Cartcomm.Map() method: periods array is null."));

        int procs = 1;

        for (int i = 0; i < dims.length; i++)
        {
            if (dims[i] < 0)
                throw error(new MPIErrDims("Error in Cartcomm.Map() method: dims["+i+"] is less than 0."));

            procs *= dims[i];
        }

        int size = this.Group().Size();
        int rank = this.Group().Rank();

        if (procs > size)
            throw error(new MPIErrArg("Error in Cartcomm.Map() method: procs <"+procs+"> is greater than size <"+size+">."));

        return ( (rank < 0) || (rank >= procs)) ? MPI.UNDEFINED : rank;
    }

    @Override
    public int Topo_test() throws MPIException
    {
        checkComm("Topo_test");
        return MPI.CART;
    }

    /* The position, or -1 if it is out of a dimension that is not periodic */
    private static int shifted(int position, int dim, boolean periodic)
    {
        if(position >= 0 && position < dim)
            return position;

        return periodic ? Math.floorMod(position, dim) : -1;
    }
}
