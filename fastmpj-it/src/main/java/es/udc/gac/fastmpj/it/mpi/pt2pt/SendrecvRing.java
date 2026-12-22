package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Status;

/**
 * Combined send and receive (MPI-1.1 3.10): in a ring every process sends to the next one and receives from the
 * previous one with one call, for every basic type with offsets, with different counts for the send and the receive
 * (the status has the count of what arrived), with the wildcards, and with a message large enough for the rendezvous
 * protocol, which would make every process wait for the next one if the call were a send followed by a receive.
 * {@code Sendrecv_replace} does the same with one buffer.
 */
@MpiProgram(np = {2, 3, 4}, timeoutSeconds = 90)
public class SendrecvRing
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 3, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();
        int right = (rank + 1) % size, left = (rank + size - 1) % size;

        for(int t = 0; t < Values.TYPES.length; t++)
        {
            mpi.Datatype type = Values.TYPES[t];
            Object out = Values.make(type, 20, rank + t), in = Values.blank(type, 30);
            Status status = MPI.COMM_WORLD.Sendrecv(out, 3, 7, type, right, 40 + t, in, 5, 10, type, left, 40 + t);

            Values.equal(type, Values.make(type, 20, left + t), 3, in, 5, 7, "the 7 elements of the previous process");
            Values.equal(type, Values.blank(type, 30), 0, in, 0, 5, "before the offset of the receive");
            Check.equal(left, status.source, Values.name(type) + ": source in the status");
            Check.equal(40 + t, status.tag, Values.name(type) + ": tag in the status");
            Check.equal(7L, status.Get_count(type), Values.name(type) + ": count in the status");
        }

        // Wildcards in the receive
        int[] got = new int[4];
        Status any = MPI.COMM_WORLD.Sendrecv(new int[] {rank, rank, rank}, 0, 3, MPI.INT, right, 99, got, 0, 4, MPI.INT, MPI.ANY_SOURCE, MPI.ANY_TAG);

        Check.equal(left, any.source, "source in the status with ANY_SOURCE");
        Check.equal(99L, any.tag, "tag in the status with ANY_TAG");
        Check.equal(3L, any.Get_count(MPI.INT), "count in the status with wildcards");
        Check.equal(new int[] {left, left, left, 0}, got, "data with wildcards");

        // Large messages
        int n = 1 << 18;
        int[] big = new int[n];
        Status large = MPI.COMM_WORLD.Sendrecv(Values.make(MPI.INT, n, rank), 0, n, MPI.INT, right, 7, big, 0, n, MPI.INT, left, 7);

        Check.equal(n, large.Get_count(MPI.INT), "count of the large message");
        Check.equal(Values.make(MPI.INT, n, left), big, "data of the large message");

        // Sendrecv_replace with every type
        for(int t = 0; t < Values.TYPES.length; t++)
        {
            mpi.Datatype type = Values.TYPES[t];
            Object buffer = Values.make(type, 12, rank + t);

            MPI.COMM_WORLD.Sendrecv_replace(buffer, 2, 7, type, right, 60 + t, left, 60 + t);
            Values.equal(type, Values.make(type, 12, left + t), 2, buffer, 2, 7, "the 7 elements that Sendrecv_replace received");
            Values.equal(type, Values.make(type, 12, rank + t), 0, buffer, 0, 2, "before the offset of Sendrecv_replace");
            Values.equal(type, Values.make(type, 12, rank + t), 9, buffer, 9, 3, "after the elements of Sendrecv_replace");
        }

        // Sendrecv_replace, small and large
        for(int count : new int[] {10, n})
        {
            int[] buffer = (int[]) Values.make(MPI.INT, count + 4, rank + count);
            Status replaced = MPI.COMM_WORLD.Sendrecv_replace(buffer, 2, count, MPI.INT, right, 8, left, 8);
            int[] expected = (int[]) Values.make(MPI.INT, count + 4, rank + count);

            System.arraycopy(Values.make(MPI.INT, count + 4, left + count), 2, expected, 2, count);
            Check.equal(expected, buffer, "buffer after Sendrecv_replace of " + count + " ints");
            Check.equal(left, replaced.source, "source in the status of Sendrecv_replace");
            Check.equal(count, replaced.Get_count(MPI.INT), "count in the status of Sendrecv_replace");
        }

        Check.done();
        MPI.Finalize();
    }
}
