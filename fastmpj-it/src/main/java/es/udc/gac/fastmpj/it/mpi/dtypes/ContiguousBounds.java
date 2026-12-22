package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_contiguous} (MPI-1.3 3.12.1, mpiJava 1.2 {@code Datatype.Contiguous}): {@code count} copies of the old type one extent apart, for any count
 * that is not negative (the type of zero copies has size 0); its size is the count times the size of the old type, and its bounds and extent are those of
 * the displacement sequence (mpiJava 1.2, 3.12). A type made from another that was made the same way, and {@code Commit}, are
 * checked too.
 */
@MpiProgram(np = {1})
public class ContiguousBounds
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Datatype base : Values.TYPES)
            for(int count : new int[] {1, 2, 3, 7, 100})
            {
                Datatype type = Datatype.Contiguous(count, base);
                String what = count + " copies of " + Values.name(base);

                type.Commit();
                Types.bounds(what, type, Model.contiguous(count, Model.basic()));

                Datatype twice = Datatype.Contiguous(2, type);
                Datatype thrice = Datatype.Contiguous(3, twice);

                twice.Commit();
                thrice.Commit();
                Types.bounds("2 copies of " + what, twice, Model.contiguous(2, Model.contiguous(count, Model.basic())));
                Types.bounds("3 copies of 2 copies of " + what, thrice, Model.contiguous(3, Model.contiguous(2, Model.contiguous(count, Model.basic()))));
            }

        Datatype empty = Datatype.Contiguous(0, MPI.INT);

        Check.equal(0, empty.Size(), "the size of 0 copies");
        Check.equal(0, Datatype.Contiguous(5, empty).Size(), "the size of 5 copies of 0 copies");

        Members.rejects("a negative count", () -> Datatype.Contiguous(-1, MPI.INT));

        Check.done();
        MPI.Finalize();
    }
}
