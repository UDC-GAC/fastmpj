package es.udc.gac.fastmpj.it.mpi.comm;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Intracomm;
import mpi.MPI;

/**
 * {@code MPI_Comm_split} (MPI-1.1 5.4.2): the processes with the same color make a communicator, ranked by key and, for
 * equal keys, by rank in the old communicator; a process with the color {@code MPI_UNDEFINED} gets {@code MPI_COMM_NULL}.
 * Each case is checked against a model that sorts a list, in {@code COMM_WORLD}, in {@code COMM_SELF}, and in communicators
 * that are the result of a split, where the rank in the communicator is not the rank in the world.
 */
@MpiProgram(np = {1, 4, 6})
public class CommSplit
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int[] everyone = Members.all(n);

        int[] zeros = new int[n];
        int[] byRank = Members.all(n);
        int[] backwards = new int[n], parity = new int[n], third = new int[n], halves = new int[n], undefinedOdd = new int[n], undefinedAll = new int[n];
        int[] partialTies = new int[n], keysOfParity = new int[n], negative = new int[n], big = new int[n];

        for(int r = 0; r < n; r++)
        {
            backwards[r] = n - r;
            parity[r] = r % 2;
            third[r] = r % 3;
            halves[r] = r / 2;
            undefinedOdd[r] = r % 2 == 0 ? 0 : MPI.UNDEFINED;
            undefinedAll[r] = MPI.UNDEFINED;
            partialTies[r] = (r / 2) % 2;
            keysOfParity[r] = (r * 7) % 3;
            negative[r] = -r;
            big[r] = r % 2 == 0 ? Integer.MAX_VALUE : 0;
        }

        int[][][] cases = {
                // color, key
                {parity, byRank},
                {third, negative},
                {zeros, backwards},
                {zeros, zeros},
                {byRank, zeros},
                {undefinedOdd, byRank},
                {undefinedAll, zeros},
                {halves, zeros},
                {parity, partialTies},
                {third, keysOfParity},
                {big, backwards}};

        for(int i = 0; i < cases.length; i++)
            split("case " + i, MPI.COMM_WORLD, everyone, cases[i][0], cases[i][1]);

        // A split of a communicator that is already the result of a split
        Intracomm odd = MPI.COMM_WORLD.Split(parity[MPI.COMM_WORLD.Rank()], n - MPI.COMM_WORLD.Rank());
        int[] oddMembers = Members.of(odd.Group());
        int s = oddMembers.length;
        int[] colors = new int[s], keys = new int[s];

        for(int i = 0; i < s; i++)
        {
            colors[i] = i / 2;
            keys[i] = -i;
        }

        split("a split of a split", odd, oddMembers, colors, keys);

        Intracomm self = ((Intracomm) MPI.COMM_SELF).Split(3, 5);

        Comms.check("a split of COMM_SELF", self, MPI.COMM_WORLD.Rank());
        Comms.check("a split of COMM_SELF with MPI.UNDEFINED", ((Intracomm) MPI.COMM_SELF).Split(MPI.UNDEFINED, 0));

        Members.rejects("Split with a negative color", () -> MPI.COMM_WORLD.Split(-2, 0));

        Check.done();
        MPI.Finalize();
    }

    /** Each process of {@code comm} takes {@code colors[its rank]} and {@code keys[its rank]}; {@code members} are the ranks of {@code comm} in the world. */
    private static void split(String what, Intracomm comm, int[] members, int[] colors, int[] keys) throws Exception
    {
        int rank = comm.Rank();
        Intracomm result = comm.Split(colors[rank], keys[rank]);
        int[] expected = Comms.splitModel(members, colors, keys, rank);

        if(expected == null)
            Check.that(result.Is_null(), what + ": the color is MPI.UNDEFINED and the result is not MPI.COMM_NULL");
        else
            Comms.check(what, result, expected);
    }
}
