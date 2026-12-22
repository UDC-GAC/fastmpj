package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;

/**
 * The markers {@code MPI.LB} and {@code MPI.UB} in the constructors other than {@code Struct} (mpiJava 1.2 3.12, "Revised definition of general datatype"): the two sets of pseudo-displacements
 * are propagated to the derived types by the same formulas as the displacements, so a type whose extent was changed by markers (the idiom of a struct with {@code MPI.LB}, the elements and
 * {@code MPI.UB}) spaces the items of the types that are made from it by its extent, not by its size. The bounds are checked against {@link Model} for the markers and for such a type under
 * {@code Contiguous}, {@code Vector}, {@code Hvector}, {@code Indexed} and {@code Hindexed}, and what a message of them takes from a buffer and puts into one with {@link Types#transfer}.
 */
@MpiProgram(np = {2})
public class MarkerTypes
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        // The markers themselves under the constructors: only the bounds, there are no elements
        for(Datatype marker : new Datatype[] {MPI.LB, MPI.UB})
        {
            Model model = marker == MPI.LB ? Model.lbMarker() : Model.ubMarker();
            String name = marker == MPI.LB ? "MPI.LB" : "MPI.UB";

            Types.bounds("3 copies of " + name, Datatype.Contiguous(3, marker), Model.contiguous(3, model));
            Types.bounds("a vector of " + name, Datatype.Vector(2, 2, 3, marker), Model.vector(2, 2, 3, model));
            Types.bounds("an hvector of " + name, Datatype.Hvector(2, 1, 5, marker), Model.hvector(2, 1, 5, model));
            Types.bounds("an indexed of " + name, Datatype.Indexed(new int[] {1, 2}, new int[] {4, -1}, marker), Model.indexed(new int[] {1, 2}, new int[] {4, -1}, model));
            Types.bounds("an hindexed of " + name, Datatype.Hindexed(new int[] {2, 1}, new int[] {-3, 6}, marker), Model.hindexed(new int[] {2, 1}, new int[] {-3, 6}, model));
        }

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
        {
            // Two elements (at 0 and 1) whose extent is 5 because the upper bound is at 5, and a one-element type whose lower bound is 2 before it
            resized(base, "elements with the upper bound at 5", new int[] {2, 1}, new int[] {0, 5}, new Datatype[] {base, MPI.UB}, new Model[] {Model.basic(), Model.ubMarker()});
            resized(base, "an element with the lower bound 2 before it", new int[] {1, 1}, new int[] {-2, 0}, new Datatype[] {MPI.LB, base}, new Model[] {Model.lbMarker(), Model.basic()});
            resized(base, "an element with both markers, the extent 3", new int[] {1, 1, 1}, new int[] {0, 0, 3}, new Datatype[] {MPI.LB, base, MPI.UB},
                    new Model[] {Model.lbMarker(), Model.basic(), Model.ubMarker()});
        }

        Check.done();
        MPI.Finalize();
    }

    /** The struct, and every constructor applied to it, with items 1 and 3 and with the bounds as the model says. */
    private static void resized(Datatype base, String what, int[] lengths, int[] displs, Datatype[] types, Model[] models) throws Exception
    {
        Datatype old = Datatype.Struct(lengths, displs, types);
        Model model = Model.struct(lengths, displs, models);
        String text = what + " of " + Values.name(base);

        old.Commit();
        check("the struct of " + text, old, model, base);

        check("3 copies of " + text, Datatype.Contiguous(3, old), Model.contiguous(3, model), base);
        check("a vector of " + text, Datatype.Vector(2, 2, 3, old), Model.vector(2, 2, 3, model), base);
        check("an hvector of " + text, Datatype.Hvector(2, 2, 11, old), Model.hvector(2, 2, 11, model), base);
        check("an indexed of " + text, Datatype.Indexed(new int[] {2, 1}, new int[] {4, 0}, old), Model.indexed(new int[] {2, 1}, new int[] {4, 0}, model), base);
        check("an hindexed of " + text, Datatype.Hindexed(new int[] {1, 2}, new int[] {20, 2}, old), Model.hindexed(new int[] {1, 2}, new int[] {20, 2}, model), base);
        check("3 copies of 2 copies of " + text, Datatype.Contiguous(3, Datatype.Contiguous(2, old)), Model.contiguous(3, Model.contiguous(2, model)), base);
    }

    private static void check(String what, Datatype type, Model model, Datatype base) throws Exception
    {
        type.Commit();
        Types.bounds(what, type, model);

        for(int count : new int[] {1, 3})
            Types.transfer(what, type, model, base, count);
    }
}
