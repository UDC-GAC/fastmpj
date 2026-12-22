package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_hindexed} (mpiJava 1.2, 3.12 {@code Datatype.Hindexed}): like the indexed type, but the displacements are indexes of the array and not extents of the old type
 * (and not bytes, unlike the other bindings of MPI).
 */
@MpiProgram(np = {2})
public class HindexedType
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int[][][] shapes = {
                {{2, 1, 3}, {0, 5, 9}},
                {{1, 2, 1}, {9, 0, 5}},
                {{3}, {2}},
                {{1, 0, 2}, {0, 3, 6}},
                {{2, 2}, {-5, 1}}};

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
            for(boolean pair : new boolean[] {false, true})
                for(int[][] shape : shapes)
                {
                    Datatype old = pair ? Datatype.Contiguous(2, base) : base;
                    Model oldModel = pair ? Model.contiguous(2, Model.basic()) : Model.basic();
                    Datatype type = Datatype.Hindexed(shape[0], shape[1], old);
                    Model model = Model.hindexed(shape[0], shape[1], oldModel);
                    String what = "an hindexed type with lengths " + java.util.Arrays.toString(shape[0]) + " and displacements " + java.util.Arrays.toString(shape[1]) + " of "
                            + (pair ? "pairs" : "basic elements");

                    type.Commit();
                    Types.bounds(what, type, model);

                    for(int count : new int[] {1, 2})
                        Types.transfer(what, type, model, base, count);
                }

        Members.rejects("arrays that are not as long as each other", () -> Datatype.Hindexed(new int[] {1, 2}, new int[] {0}, MPI.INT));
        Members.rejects("more displacements than block lengths", () -> Datatype.Hindexed(new int[] {1}, new int[] {0, 1}, MPI.INT));

        Check.done();
        MPI.Finalize();
    }
}
