package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.Status;

/**
 * {@code Probe} of a message of objects that a derived type sent: the status counts the items of the type, and the objects as elements (the number of objects of the message is
 * what niodev and smdev say, and what mpidev cannot, see {@link es.udc.gac.fastmpj.it.mpi.pt2pt.ProbeObjects}). The same with {@code MPI.INT} is part of {@link DerivedComm}.
 */
@MpiProgram(np = {2}, knownFailures = @MpiProgram.Failure(device = MpiProgram.Device.MPIDEV, reason = "mpidev cannot tell the number of objects of a message that is probed, the count is 0"))
public class DerivedProbeObjects
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank();
        Datatype base = MPI.OBJECT, type = Datatype.Vector(2, 2, 3, base);
        Object twelve = Values.make(base, 12, 13);

        type.Commit();

        if(rank == 0)
            MPI.COMM_WORLD.Isend(twelve, 0, 2, type, 1, 2200).Wait();
        else
        {
            Status probed = MPI.COMM_WORLD.Probe(0, 2200);
            String what = " of a probed message of 2 items of a vector of objects";

            Check.equal(2, probed.Get_count(type), "the count" + what);
            Check.equal(8, probed.Get_elements(type), "the elements" + what);
            Check.equal(8, probed.Get_count(base), "the count as objects" + what);

            Object got = Values.blank(base, 8), expected = Values.blank(base, 8);
            int[] picked = {0, 1, 3, 4, 5, 6, 8, 9};

            MPI.COMM_WORLD.Recv(got, 0, 8, base, 0, 2200);

            for(int e = 0; e < 8; e++)
                Array.set(expected, e, Array.get(twelve, picked[e]));

            Values.equal(base, expected, 0, got, 0, 8, "the message of 2 items of a vector received as objects");
        }

        Check.done();
        MPI.Finalize();
    }
}
