package mpi;

/** The description of a Cartesian topology, as {@link Cartcomm#Get()} returns it. */
public class CartParms
{
    /** Number of processes in each dimension. */
    public int[] dims;
    /** {@code true} for each dimension that is periodic. */
    public boolean[] periods;
    /** Coordinates of the calling process in the grid. */
    public int[] coords;

    CartParms(int[] dims, boolean[] periods)
    {
        this.dims = new int[dims.length];
        this.periods = new boolean[periods.length];
        System.arraycopy(dims, 0, this.dims, 0, dims.length);
        System.arraycopy(periods, 0, this.periods, 0, periods.length);
    }

    int[] getDims() {
        return dims;
    }

    boolean[] getPeriods() {
        return periods;
    }

    int[] getCoords() {
        return coords;
    }

    void setCoords(int[] coords) {
        this.coords = coords;
    }
}
