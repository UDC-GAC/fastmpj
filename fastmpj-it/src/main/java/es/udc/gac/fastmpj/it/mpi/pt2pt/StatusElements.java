package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.MPI;
import mpi.Status;

/**
 * Getting the number of basic elements from a status (MPI-1.1 3.12.5, {@code MPI_GET_ELEMENTS}): for a basic type it is
 * the number of elements of that type, the same as {@code Get_count}, and for a message that is not a whole number of
 * elements it is {@code UNDEFINED}; for objects, the number of objects. Every even rank sends to the next one.
 */
@MpiProgram(np = {2, 4})
public class StatusElements
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int peer = rank ^ 1;

        if(rank % 2 == 0)
        {
            MPI.COMM_WORLD.Send(Values.make(MPI.DOUBLE, 7, 1), 0, 7, MPI.DOUBLE, peer, 1);
            MPI.COMM_WORLD.Send(Values.make(MPI.INT, 5, 2), 0, 5, MPI.INT, peer, 2);
            MPI.COMM_WORLD.Send(Values.make(MPI.BYTE, 3, 3), 0, 3, MPI.BYTE, peer, 3);
            MPI.COMM_WORLD.Send(Values.make(MPI.OBJECT, 4, 4), 0, 4, MPI.OBJECT, peer, 4);
        }
        else
        {
            Status doubles = MPI.COMM_WORLD.Recv(new double[10], 0, 10, MPI.DOUBLE, peer, 1);

            Check.equal(7L, doubles.Get_elements(MPI.DOUBLE), "elements of a message of 7 doubles asked as DOUBLE");

            Status ints = MPI.COMM_WORLD.Recv(new int[10], 0, 10, MPI.INT, peer, 2);

            Check.equal(5L, ints.Get_elements(MPI.INT), "elements of a message of 5 ints asked as INT");

            Status bytes = MPI.COMM_WORLD.Recv(new byte[10], 0, 10, MPI.BYTE, peer, 3);

            Check.equal(3L, bytes.Get_elements(MPI.BYTE), "elements of a message of 3 bytes asked as BYTE");
            Check.equal(MPI.UNDEFINED, bytes.Get_elements(MPI.INT), "elements of a message of 3 bytes asked as INT");

            Status objects = MPI.COMM_WORLD.Recv(new Object[10], 0, 10, MPI.OBJECT, peer, 4);

            Check.equal(4L, objects.Get_elements(MPI.OBJECT), "elements of a message of 4 objects asked as OBJECT");
        }

        Check.done();
        MPI.Finalize();
    }
}
