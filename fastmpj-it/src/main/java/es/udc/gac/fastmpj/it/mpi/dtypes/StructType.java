package es.udc.gac.fastmpj.it.mpi.dtypes;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.MPI;

/**
 * {@code MPI_Type_struct} and the markers {@code MPI_LB} and {@code MPI_UB} (MPI-1.3 3.12.1 and 3.12.3, mpiJava 1.2 {@code Datatype.Struct}): blocks of copies of different
 * types at displacements that are indexes of the array, all with the same base type in mpiJava (the blocks of mixed types of the C binding are not there). A
 * marker has no elements but it moves the bounds: the lower bound is the least of the displacements of {@code MPI.LB} and the upper bound is the greatest of those of
 * {@code MPI.UB}, so the extent, and where the second item of a message starts, can be what the user wants.
 */
@MpiProgram(np = {2})
public class StructType
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        for(Datatype base : new Datatype[] {MPI.INT, MPI.DOUBLE, MPI.OBJECT})
        {
            Datatype pair = Datatype.Contiguous(2, base);

            pair.Commit();

            // Blocks of one type, and of a basic type and a contiguous one
            check("two blocks of one type", base, new int[] {2, 3}, new int[] {0, 5}, new Datatype[] {base, base}, new Model[] {Model.basic(), Model.basic()});
            check("a block of pairs and a block of basic elements", base, new int[] {2, 3}, new int[] {0, 6}, new Datatype[] {pair, base},
                    new Model[] {Model.contiguous(2, Model.basic()), Model.basic()});
            check("blocks in the reverse order", base, new int[] {1, 2}, new int[] {8, 0}, new Datatype[] {base, pair},
                    new Model[] {Model.basic(), Model.contiguous(2, Model.basic())});

            // The markers: LB at -1 and UB at 4 around two elements, so that the extent is 5
            check("the markers around a block", base, new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Datatype[] {MPI.LB, base, MPI.UB},
                    new Model[] {Model.lbMarker(), Model.basic(), Model.ubMarker()});
            check("an upper bound after the elements", base, new int[] {1, 1}, new int[] {0, 3}, new Datatype[] {base, MPI.UB}, new Model[] {Model.basic(), Model.ubMarker()});
            check("a lower bound before the elements", base, new int[] {1, 2}, new int[] {-2, 0}, new Datatype[] {MPI.LB, base}, new Model[] {Model.lbMarker(), Model.basic()});
        }

        // Components that are not basic types: the derived types of mpiJava have one basic type, whatever the shape, and a Struct can be a component of another
        Datatype gaps = Datatype.Vector(2, 2, 3, MPI.INT), shuffled = Datatype.Indexed(new int[] {2, 1}, new int[] {3, 0}, MPI.INT);
        Model gapsModel = Model.vector(2, 2, 3, Model.basic()), shuffledModel = Model.indexed(new int[] {2, 1}, new int[] {3, 0}, Model.basic());

        gaps.Commit();
        shuffled.Commit();
        check("a vector and an indexed", MPI.INT, new int[] {2, 1}, new int[] {1, 30}, new Datatype[] {gaps, shuffled}, new Model[] {gapsModel, shuffledModel});

        Datatype inner = Datatype.Struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Datatype[] {MPI.LB, MPI.INT, MPI.UB});
        Model innerModel = Model.struct(new int[] {1, 2, 1}, new int[] {-1, 0, 4}, new Model[] {Model.lbMarker(), Model.basic(), Model.ubMarker()});

        inner.Commit();
        check("a struct with markers in a struct", MPI.INT, new int[] {3, 1}, new int[] {0, 20}, new Datatype[] {inner, MPI.INT}, new Model[] {innerModel, Model.basic()});

        // Blocks of no copies, and no blocks: nothing in the sequence
        check("a block of no copies", MPI.INT, new int[] {0, 2}, new int[] {7, 1}, new Datatype[] {MPI.INT, MPI.INT}, new Model[] {Model.basic(), Model.basic()});
        Check.equal(0, Datatype.Struct(new int[0], new int[0], new Datatype[0]).Size(), "the size of a struct without blocks");
        Check.equal(0, Datatype.Struct(new int[] {0, 0}, new int[] {3, 8}, new Datatype[] {MPI.INT, MPI.INT}).Size(), "the size of a struct whose blocks have no copies");

        // The marker of the lower bound wins even if the elements are before it
        check("a lower bound after the elements", MPI.INT, new int[] {2, 1}, new int[] {0, 3}, new Datatype[] {MPI.INT, MPI.LB}, new Model[] {Model.basic(), Model.lbMarker()});

        // A type that is only markers has no elements and no base type, but it has bounds
        Types.bounds("markers only", Datatype.Struct(new int[] {1, 1}, new int[] {-3, 6}, new Datatype[] {MPI.LB, MPI.UB}),
                Model.struct(new int[] {1, 1}, new int[] {-3, 6}, new Model[] {Model.lbMarker(), Model.ubMarker()}));

        // MPI.PACKED has the base type byte (mpiJava 1.2 3.12), as MPI.BYTE has
        Types.bounds("bytes and packed bytes", Datatype.Struct(new int[] {1, 2}, new int[] {0, 1}, new Datatype[] {MPI.BYTE, MPI.PACKED}),
                Model.struct(new int[] {1, 2}, new int[] {0, 1}, new Model[] {Model.basic(), Model.basic()}));

        Members.rejects("arrays that are not as long as each other", () -> Datatype.Struct(new int[] {1, 2}, new int[] {0}, new Datatype[] {MPI.INT, MPI.INT}));
        Members.rejects("an array of types that is shorter", () -> Datatype.Struct(new int[] {1, 2}, new int[] {0, 1}, new Datatype[] {MPI.INT}));
        Members.rejects("a null array of types", () -> Datatype.Struct(new int[] {1}, new int[] {0}, null));
        Members.rejects("a null array of block lengths", () -> Datatype.Struct(null, new int[] {0}, new Datatype[] {MPI.INT}));
        Members.rejects("a null type", () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 1}, new Datatype[] {MPI.INT, null}));
        Members.rejects("a negative block length", () -> Datatype.Struct(new int[] {1, -1}, new int[] {0, 1}, new Datatype[] {MPI.INT, MPI.INT}));
        Members.rejects("a vector of doubles and ints", () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 9}, new Datatype[] {Datatype.Vector(2, 1, 2, MPI.DOUBLE), MPI.INT}));
        Members.rejects("types that do not have the same base type", () -> Datatype.Struct(new int[] {1, 1}, new int[] {0, 1}, new Datatype[] {MPI.INT, MPI.DOUBLE}));

        Check.done();
        MPI.Finalize();
    }

    private static void check(String what, Datatype base, int[] lengths, int[] displacements, Datatype[] types, Model[] models) throws Exception
    {
        Datatype type = Datatype.Struct(lengths, displacements, types);
        Model model = Model.struct(lengths, displacements, models);

        type.Commit();
        Types.bounds(what, type, model);

        for(int count : new int[] {1, 3})
            Types.transfer(what, type, model, base, count);
    }
}
