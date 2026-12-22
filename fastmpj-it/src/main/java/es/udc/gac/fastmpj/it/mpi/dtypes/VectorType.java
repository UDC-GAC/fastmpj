package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_vector} (MPI-1.3 3.12.1, mpiJava 1.2 {@code Datatype.Vector}): {@code count} blocks of {@code blocklength} copies of the old type, with {@code stride} extents
 * between the starts of the blocks (the stride can be negative); the size, bounds and extent are those of the displacement sequence of mpiJava 1.2 (3.12), and
 * a message takes the elements that the sequence says, one extent apart for each item, from an array and leaves the rest of the array as it was. The old type is
 * a basic one and a contiguous one, and each is used with the types of the elements that a message can carry.
 */
@MpiProgram(np = {2})
public class VectorType
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int[][] shapes = {{2, 3, 4}, {3, 1, 5}, {4, 2, 2}, {1, 1, 1}, {3, 1, -2}, {3, 2, -3}, {2, 0, 3}};

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
            for(boolean pair : new boolean[] {false, true})
                for(int[] shape : shapes)
                {
                    Datatype old = pair ? Datatype.Contiguous(2, base) : base;
                    Model oldModel = pair ? Model.contiguous(2, Model.basic()) : Model.basic();
                    Datatype type = Datatype.Vector(shape[0], shape[1], shape[2], old);
                    Model model = Model.vector(shape[0], shape[1], shape[2], oldModel);
                    String what = "a vector of " + shape[0] + " blocks of " + shape[1] + " with stride " + shape[2] + " of " + (pair ? "pairs" : "basic elements");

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

        Members.rejects("a negative count", () -> Datatype.Vector(-1, 1, 1, MPI.INT));
        Members.rejects("a negative block length", () -> Datatype.Vector(1, -1, 1, MPI.INT));

        Check.done();
        MPI.Finalize();
    }
}
