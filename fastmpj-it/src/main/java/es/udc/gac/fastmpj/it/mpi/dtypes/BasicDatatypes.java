package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * The predefined datatypes (mpiJava 1.2, 3.12): each one has a displacement sequence of a single 0, in units of the index of the buffer array, so its
 * size is 1, its lower bound 0, its upper bound 1 and its extent 1; the markers {@code MPI.LB} and {@code MPI.UB} have an empty sequence, so
 * their size is 0.
 */
@MpiProgram(np = {1})
public class BasicDatatypes
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        Datatype[] types = {MPI.BYTE, MPI.CHAR, MPI.SHORT, MPI.BOOLEAN, MPI.INT, MPI.LONG, MPI.FLOAT, MPI.DOUBLE, MPI.OBJECT, MPI.PACKED};

        for(Datatype type : types)
            Types.bounds(type == MPI.PACKED ? "MPI.PACKED" : Values.name(type), type, Model.basic());

        // Their displacement sequence is empty and the pseudo-displacement is 0, so by the formulas of mpiJava 1.2 3.12 the bounds of MPI.LB are 0 and 1 and the ones of MPI.UB are 0 and 0
        Types.bounds("MPI.LB", MPI.LB, Model.lbMarker());
        Types.bounds("MPI.UB", MPI.UB, Model.ubMarker());

        Check.done();
        MPI.Finalize();
    }
}
