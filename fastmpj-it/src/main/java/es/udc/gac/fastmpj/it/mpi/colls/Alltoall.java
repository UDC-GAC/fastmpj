package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * All to all (MPI-1.1 4.8, {@code MPI_ALLTOALL}): the block number j of the send buffer of process i (blocks of {@code count}
 * elements from the send offset) is the block number i of the receive buffer of process j (from its receive offset), and
 * nothing else of the receive buffers changes. Every basic type, counts from empty to large ones.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = {
        @MpiProgram.Algorithms(operation = "alltoall", values = {70, 71, 72, 73}, np = {3, 4, 8}, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV}),
        @MpiProgram.Algorithms(operation = "alltoall", values = {70, 71, 72, 73}, np = {3, 4}, devices = {MpiProgram.Device.IBVDEV})})
public class Alltoall
{
    private static final int[] COUNTS = {0, 1, 17, 1000, 20000}, OBJECT_COUNTS = {0, 1, 17, 100};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            Datatype type = Values.TYPES[t];

            for(int count : type == MPI.OBJECT ? OBJECT_COUNTS : COUNTS)
            {
                String what = Values.name(type) + ", " + count + " elements per pair";
                Object received = Values.blank(type, size * count + 9);
                Object expected = Values.blank(type, size * count + 9);

                MPI.COMM_WORLD.Alltoall(Values.make(type, size * count + 7, 100 * rank + t), 3, count, type, received, 4, count, type);

                for(int source = 0; source < size; source++)
                    System.arraycopy(Values.make(type, size * count + 7, 100 * source + t), 3 + rank * count, expected, 4 + source * count, count);

                Values.equal(type, expected, 0, received, 0, size * count + 9, what + ": the buffer");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
