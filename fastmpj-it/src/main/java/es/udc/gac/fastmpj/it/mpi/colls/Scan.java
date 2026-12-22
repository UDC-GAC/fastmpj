package es.udc.gac.fastmpj.it.mpi.colls;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;

/**
 * Scan (MPI-1.1 4.11, {@code MPI_SCAN}): the process of rank i receives the combination of the contributions of the processes
 * 0 to i (itself included), with each predefined operation and the types that it accepts, at its receive offset;
 * nothing else of its buffer changes.
 */
@MpiProgram(np = {1, 2, 3, 4, 5, 8}, timeoutSeconds = 60, algorithms = @MpiProgram.Algorithms(operation = "scan", values = {120, 121}, np = {3, 4, 8}))
public class Scan
{
    private static final int[] COUNTS = {1, 17, 3000};

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int rank = MPI.COMM_WORLD.Rank();

        for(Reductions.Predefined predefined : Reductions.PREDEFINED)
            for(Datatype type : predefined.types)
                for(int count : COUNTS)
                {
                    String what = predefined + " of " + count + " " + Reductions.name(type);
                    Object mine = Reductions.padded(Reductions.contribution(predefined.kind, type, count, rank, count), 2, 3);
                    Object result = Reductions.padded(Reductions.blank(type, count), 3, 4);

                    MPI.COMM_WORLD.Scan(mine, 2, result, 3, count, type, predefined.op);
                    Reductions.check(Reductions.fold(predefined.kind, type, count, 0, rank, count), result, 3, 3, 4, what);
                }

        Check.done();
        MPI.Finalize();
    }
}
