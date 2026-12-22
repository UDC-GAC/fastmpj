package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * All to all with a count per pair (MPI-1.1 4.8, {@code MPI_ALLTOALLV}): process i sends to process j the block of its send buffer
 * that starts at the displacement that it gives for j (relative to its send offset) and has a count that depends on the
 * pair (some are empty), and j receives it at the displacement that it gives for i, with gaps between the blocks and
 * in any order of the ranks, on both sides; nothing else of the receive buffers changes.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = {
        @MpiProgram.Algorithms(operation = "alltoallv", values = {80, 81, 82, 83}, np = {3, 4, 8}, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV}),
        @MpiProgram.Algorithms(operation = "alltoallv", values = {80, 81, 82, 83}, np = {3, 4}, devices = {MpiProgram.Device.IBVDEV})})
public class Alltoallv
{
    private static final int[] UNITS = {1, 300, 8000}, OBJECT_UNITS = {1, 10};
    /** Gap between blocks and whether they are in the reverse order: contiguous (the usual case, with its offset), with gaps, and with gaps in reverse. */
    private static final int[][] LAYOUTS = {{0, 0}, {2, 0}, {2, 1}};

    /** How many elements process {@code from} sends to process {@code to}. */
    private static int sent(int from, int to, int unit)
    {
        return ((from + 2 * to) % 4) * unit;
    }

    private static int[] row(int me, int size, int unit, boolean transposed)
    {
        int[] counts = new int[size];

        for(int other = 0; other < size; other++)
            counts[other] = transposed ? sent(other, me, unit) : sent(me, other, unit);

        return counts;
    }

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            Datatype type = Values.TYPES[t];

            for(int unit : type == MPI.OBJECT ? OBJECT_UNITS : UNITS)
                for(int variant = 0; variant < LAYOUTS.length; variant++)
                    {
                        int[] sendLayout = LAYOUTS[variant], receiveLayout = LAYOUTS[(variant + 1) % LAYOUTS.length];
                        boolean sendReversed = sendLayout[1] == 1, receiveReversed = receiveLayout[1] == 1;

                        int[] sendCounts = row(rank, size, unit, false), receiveCounts = row(rank, size, unit, true);
                        int[] sendDispls = Layouts.displs(sendCounts, sendLayout[0], sendReversed), receiveDispls = Layouts.displs(receiveCounts, receiveLayout[0], receiveReversed);
                        int receiveLength = Layouts.span(receiveCounts, receiveDispls) + 9;
                        String what = Values.name(type) + ", unit " + unit + ", send " + (sendLayout[0] == 0 ? "contiguous" : sendReversed ? "gaps, reversed" : "gaps") + ", receive " + (receiveLayout[0] == 0 ? "contiguous" : receiveReversed ? "gaps, reversed" : "gaps");
                        Object received = Values.blank(type, receiveLength);
                        Object expected = Values.blank(type, receiveLength);

                        MPI.COMM_WORLD.Alltoallv(Values.make(type, Layouts.span(sendCounts, sendDispls) + 7, 100 * rank + t), 3, sendCounts, sendDispls, type, received, 4, receiveCounts,
                                receiveDispls, type);

                        for(int source = 0; source < size; source++)
                        {
                            int[] theirCounts = row(source, size, unit, false);
                            int[] theirDispls = Layouts.displs(theirCounts, sendLayout[0], sendReversed);

                            System.arraycopy(Values.make(type, Layouts.span(theirCounts, theirDispls) + 7, 100 * source + t), 3 + theirDispls[rank], expected, 4 + receiveDispls[source],
                                    receiveCounts[source]);
                        }

                        Values.equal(type, expected, 0, received, 0, receiveLength, what + ": the buffer");
                    }
        }

        Check.done();
        MPI.Finalize();
    }
}
