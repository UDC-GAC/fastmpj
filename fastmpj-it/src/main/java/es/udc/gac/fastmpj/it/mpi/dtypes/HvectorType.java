package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_hvector} (mpiJava 1.2, 3.12 {@code Datatype.Hvector}): like the vector, but the stride is a number of indexes of the array, not of extents of the old type
 * (and not bytes, unlike the other bindings of MPI). With an old type of extent 2 and a stride of 5, the blocks start 5 indexes apart.
 */
@MpiProgram(np = {2})
public class HvectorType
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        // The blocks do not overlap, also when the old type is a pair (extent 2): a receive with a type that overlaps is erroneous (MPI-1.3 3.12.5)
        int[][] shapes = {{2, 3, 7}, {3, 1, 4}, {2, 2, 6}, {1, 1, 1}, {3, 1, -3}, {2, 0, 3}};

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
            for(boolean pair : new boolean[] {false, true})
                for(int[] shape : shapes)
                {
                    Datatype old = pair ? Datatype.Contiguous(2, base) : base;
                    Model oldModel = pair ? Model.contiguous(2, Model.basic()) : Model.basic();
                    Datatype type = Datatype.Hvector(shape[0], shape[1], shape[2], old);
                    Model model = Model.hvector(shape[0], shape[1], shape[2], oldModel);
                    String what = "an hvector of " + shape[0] + " blocks of " + shape[1] + " with stride " + shape[2] + " of " + (pair ? "pairs" : "basic elements");

                    type.Commit();

                    if(model.size() > 0)
                    {
                        Types.bounds(what, type, model);

                        for(int count : new int[] {1, 2})
                            Types.transfer(what, type, model, base, count);
                    }
                    else
                        Check.equal(0, type.Size(), what + ": Size");
                }

        Members.rejects("a negative count", () -> Datatype.Hvector(-1, 1, 1, MPI.INT));

        Check.done();
        MPI.Finalize();
    }
}
