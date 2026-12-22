package es.udc.gac.fastmpj.it.mpi;

import java.lang.reflect.Array;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;

import mpi.MPI;
import mpi.MPIException;

/**
 * What the programs of the suite use to say that something is wrong, and that they have finished.
 *
 * <p>A check that fails throws {@link CheckFailed} with what was checked and what was found, and the name of the
 * rank. The first failure ends the rank (exit code 1) and the runtime aborts the job, so a program does not go on
 * with data that it already knows to be wrong. A program that reaches the end calls {@link #done()}: only a run
 * that ends with exit code 0 and printed that line counts as good, so a program that leaves quietly does not
 * look like a success.
 */
public final class Check
{
    private Check()
    {}

    public static void that(boolean condition, String what)
    {
        if(!condition)
            fail(what);
    }

    public static void equal(long expected, long actual, String what)
    {
        if(expected != actual)
            fail(what + ": expected <" + expected + "> but was <" + actual + ">");
    }

    /** {@code NaN} is equal to {@code NaN}: what is checked is that the result is the one that was expected. */
    public static void equal(double expected, double actual, double tolerance, String what)
    {
        if(Double.isNaN(expected) && Double.isNaN(actual))
            return;

        if(!(Math.abs(expected - actual) <= tolerance))
            fail(what + ": expected <" + expected + "> but was <" + actual + ">");
    }

    /** Compares by content, also arrays (of any type and depth). */
    public static void equal(Object expected, Object actual, String what)
    {
        if(Objects.deepEquals(expected, actual))
            return;

        String difference = "";

        if(expected != null && actual != null && expected.getClass().isArray() && actual.getClass().isArray())
            difference = firstDifference(expected, actual);

        fail(what + ": expected <" + show(expected) + "> but was <" + show(actual) + ">" + difference);
    }

    /** Fails if the number of processes of the job is not one of the allowed. */
    public static void processes(int... allowed)
    {
        try
        {
            requireProcesses(MPI.COMM_WORLD.Size(), allowed);
        }
        catch(MPIException e)
        {
            throw new CheckFailed("the number of processes could not be read: " + e);
        }
    }

    /** A wrong number of processes is a failure, not a reason to leave quietly: the harness runs each program with the numbers that it declares. */
    public static void requireProcesses(int actual, int... allowed)
    {
        for(int n : allowed)
            if(n == actual)
                return;

        String needed = allowed.length == 1 ? "exactly " + allowed[0] : Arrays.stream(allowed).mapToObj(String::valueOf).collect(Collectors.joining(" or "));
        fail("this program needs " + needed + " processes, got " + actual);
    }

    public static void fail(String what)
    {
        throw new CheckFailed(rank() + what);
    }

    /**
     * The program reached its end without a failure: after a barrier, so that no rank is still checking, rank 0
     * prints {@code PASSED <class>}. Call it before {@code MPI.Finalize}.
     */
    public static void done() throws MPIException
    {
        Class<?> program = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).getCallerClass();

        MPI.COMM_WORLD.Barrier();

        if(MPI.COMM_WORLD.Rank() == 0)
        {
            System.out.println("PASSED " + program.getName());
            System.out.flush();
        }
    }

    /** Prefix with the rank, if MPI is running (the checks can also be used before MPI.Init and in unit tests). */
    private static String rank()
    {
        try
        {
            return MPI.COMM_WORLD == null ? "" : "rank " + MPI.COMM_WORLD.Rank() + ": ";
        }
        catch(MPIException | LinkageError e)
        {
            return "";
        }
    }

    private static final int SHOWN = 16;

    /** An array is shown with its first elements and its length: a payload can have millions of them. */
    private static String show(Object value)
    {
        if(value == null || !value.getClass().isArray())
            return String.valueOf(value);

        int length = Array.getLength(value), shown = Math.min(length, SHOWN);
        Object[] head = new Object[shown];

        for(int i = 0; i < shown; i++)
            head[i] = Array.get(value, i);

        String text = Arrays.deepToString(head);

        return length > shown ? text.substring(0, text.length() - 1) + ", ... (" + length + " elements)]" : text;
    }

    private static String firstDifference(Object expected, Object actual)
    {
        int expectedLength = Array.getLength(expected), actualLength = Array.getLength(actual);

        if(expectedLength != actualLength)
            return " (length " + expectedLength + " instead of " + actualLength + ")";

        for(int i = 0; i < expectedLength; i++)
            if(!Objects.deepEquals(Array.get(expected, i), Array.get(actual, i)))
                return " (first difference at index " + i + ": expected <" + show(Array.get(expected, i)) + "> but was <" + show(Array.get(actual, i)) + ">)";

        return "";
    }
}
