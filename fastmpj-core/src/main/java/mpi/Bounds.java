package mpi;

/**
 * What a datatype has to remember of its displacements so that the derived types can compute their bounds (mpiJava 1.2 3.12, "Revised definition of general datatype"): the set of
 * the proper displacements, the set of the pseudo-displacements of the markers {@code MPI.LB} and the one of {@code MPI.UB}. The bounds only depend on the least and the greatest element
 * of each set, and a replication of the type at some positions shifts the three sets by them, so the sets are kept as ranges.
 */
final class Bounds
{
    /** The least and the greatest element of a set of displacements, or nothing if the set is empty. */
    static final class Range
    {
        static final Range EMPTY = new Range(true, 0, 0);

        final boolean empty;
        final long min;
        final long max;

        private Range(boolean empty, long min, long max)
        {
            this.empty = empty;
            this.min = min;
            this.max = max;
        }

        static Range of(long min, long max)
        {
            return new Range(false, min, max);
        }

        /** The set of the elements shifted by each of the positions, of which {@code minShift} is the least and {@code maxShift} the greatest. */
        Range spread(long minShift, long maxShift)
        {
            return empty ? EMPTY : of(min + minShift, max + maxShift);
        }

        Range union(Range other)
        {
            if(empty)
                return other;

            return other.empty ? this : of(Math.min(min, other.min), Math.max(max, other.max));
        }
    }

    static final Bounds NOTHING = new Bounds(Range.EMPTY, Range.EMPTY, Range.EMPTY);

    final Range proper;
    final Range lb;
    final Range ub;

    Bounds(Range proper, Range lb, Range ub)
    {
        this.proper = proper;
        this.lb = lb;
        this.ub = ub;
    }

    /** One element at 0: the basic types other than the markers. */
    static Bounds basic()
    {
        return new Bounds(Range.of(0, 0), Range.EMPTY, Range.EMPTY);
    }

    /** The elements 0 to size - 1 and no marker: a block of elements. */
    static Bounds block(int size)
    {
        return size > 0 ? new Bounds(Range.of(0, size - 1), Range.EMPTY, Range.EMPTY) : NOTHING;
    }

    static Bounds lbMarker()
    {
        return new Bounds(Range.EMPTY, Range.of(0, 0), Range.EMPTY);
    }

    static Bounds ubMarker()
    {
        return new Bounds(Range.EMPTY, Range.EMPTY, Range.of(0, 0));
    }

    /** The bounds of a type that has copies of this one at positions that go from {@code minShift} to {@code maxShift}. */
    Bounds spread(long minShift, long maxShift)
    {
        return new Bounds(proper.spread(minShift, maxShift), lb.spread(minShift, maxShift), ub.spread(minShift, maxShift));
    }

    Bounds union(Bounds other)
    {
        return new Bounds(proper.union(other.proper), lb.union(other.lb), ub.union(other.ub));
    }

    boolean hasMarkers()
    {
        return !lb.empty || !ub.empty;
    }

    private Range all()
    {
        return proper.union(lb).union(ub);
    }

    /** The least element of the markers of the lower bound or, if there are none, of every displacement; 0 if there are none (the bounds are undefined). */
    long lower()
    {
        if(!lb.empty)
            return lb.min;

        Range all = all();

        return all.empty ? 0 : all.min;
    }

    /** The greatest element of the markers of the upper bound or, if there are none, one more than the greatest of every displacement; 0 if there are none. */
    long upper()
    {
        if(!ub.empty)
            return ub.max;

        Range all = all();

        return all.empty ? 0 : all.max + 1;
    }
}
