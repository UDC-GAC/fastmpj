package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * Gather to all (MPI-1.1 4.7, {@code MPI_ALLGATHER}): every process receives the {@code count} elements that each process sends
 * (from its send offset), one block after the other in the order of the ranks, starting at its receive offset;
 * the rest of its buffer does not change. Every basic type, counts from empty to large ones.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = {
        @MpiProgram.Algorithms(operation = "allgather", values = {50, 51, 52, 53, 54, 55}, np = {3, 4, 8}, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV}),
        @MpiProgram.Algorithms(operation = "allgather", values = {50, 51, 52, 53, 54, 55}, np = {3, 4}, devices = {MpiProgram.Device.IBVDEV})})
public class Allgather
{
    private static final int[] COUNTS = {0, 1, 17, 1500, 40000}, OBJECT_COUNTS = {0, 1, 17, 200};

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
                String what = Values.name(type) + ", " + count + " elements per process";
                Object received = Values.blank(type, size * count + 11);
                Object expected = Values.blank(type, size * count + 11);

                MPI.COMM_WORLD.Allgather(Values.make(type, count + 8, 100 * rank + t), 2, count, type, received, 5, count, type);

                for(int source = 0; source < size; source++)
                    System.arraycopy(Values.make(type, count + 8, 100 * source + t), 2, expected, 5 + source * count, count);

                Values.equal(type, expected, 0, received, 0, size * count + 11, what + ": the buffer");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
