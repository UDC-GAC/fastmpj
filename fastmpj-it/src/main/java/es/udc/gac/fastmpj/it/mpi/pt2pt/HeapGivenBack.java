package es.udc.gac.fastmpj.it.mpi.pt2pt;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;

/**
 * Large messages in new arrays, in rounds. After each round the arrays are garbage and the virtual machine may give their memory back to the system, and
 * take it again for the arrays of the next round, at the same addresses but with other memory behind. A device that registers the memory of its messages with the
 * network must not use then what it registered before: the data would come from the old memory, or go to it, without any error.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.IBVDEV})
public class HeapGivenBack
{
    private static final int ROUNDS = 5, ARRAYS = 150, LENGTH = 1 << 20;

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();
        int wrong = 0;

        for(int round = 0; round < ROUNDS; round++)
        {
            byte[][] arrays = new byte[ARRAYS][];

            for(int i = 0; i < ARRAYS; i++)
            {
                byte value = (byte) (1 + (round * 31 + i) % 100);

                arrays[i] = new byte[LENGTH];

                if(rank == 0)
                {
                    Arrays.fill(arrays[i], value);
                    MPI.COMM_WORLD.Send(arrays[i], 0, LENGTH, MPI.BYTE, 1, 1);
                }
                else
                {
                    byte[] expected = new byte[LENGTH];

                    Arrays.fill(expected, value);
                    MPI.COMM_WORLD.Recv(arrays[i], 0, LENGTH, MPI.BYTE, 0, 1);

                    if(!Arrays.equals(expected, arrays[i]))
                        wrong++;
                }
            }

            arrays = null;
            System.gc();
        }

        Check.equal(0, wrong, "messages with wrong data, of " + ROUNDS * ARRAYS);
        Check.done();
        MPI.Finalize();
    }
}
