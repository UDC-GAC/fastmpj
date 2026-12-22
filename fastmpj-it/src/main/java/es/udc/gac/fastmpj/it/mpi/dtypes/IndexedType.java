package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_indexed} (MPI-1.3 3.12.1, mpiJava 1.2 {@code Datatype.Indexed}): blocks of different lengths, each at a displacement in extents of the old type, in
 * any order, with empty blocks too; the number of blocks is the length of the arrays, which have to be as long as each other. The size, bounds and extent
 * are those of mpiJava 1.2 (3.12), and a message takes the elements that the sequence says.
 */
@MpiProgram(np = {2})
public class IndexedType
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int[][][] shapes = {
                {{2, 1, 3}, {0, 4, 7}},
                {{1, 2, 1}, {6, 0, 3}},
                {{3}, {2}},
                {{1, 0, 2}, {0, 3, 5}},
                {{2, 2}, {-3, 1}}};

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
            for(boolean pair : new boolean[] {false, true})
                for(int[][] shape : shapes)
                {
                    Datatype old = pair ? Datatype.Contiguous(2, base) : base;
                    Model oldModel = pair ? Model.contiguous(2, Model.basic()) : Model.basic();
                    Datatype type = Datatype.Indexed(shape[0], shape[1], old);
                    Model model = Model.indexed(shape[0], shape[1], oldModel);
                    String what = "an indexed type with lengths " + java.util.Arrays.toString(shape[0]) + " and displacements " + java.util.Arrays.toString(shape[1]) + " of "
                            + (pair ? "pairs" : "basic elements");

                    type.Commit();
                    Types.bounds(what, type, model);

                    for(int count : new int[] {1, 2})
                        Types.transfer(what, type, model, base, count);
                }

        Members.rejects("arrays that are not as long as each other", () -> Datatype.Indexed(new int[] {1, 2}, new int[] {0}, MPI.INT));
        Members.rejects("more displacements than block lengths", () -> Datatype.Indexed(new int[] {1}, new int[] {0, 1}, MPI.INT));
        Members.rejects("a negative block length", () -> Datatype.Indexed(new int[] {-1}, new int[] {0}, MPI.INT));

        Check.done();
        MPI.Finalize();
    }
}
