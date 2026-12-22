package es.udc.gac.fastmpj.it.mpi.colls;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.it.mpi.group.Members;
import mpi.Datatype;
import mpi.Group;
import mpi.Intracomm;
import mpi.MPI;
import mpi.MPIException;
import mpi.Op;
import mpi.User_function;

/**
 * The collective operations in communicators that are not {@code COMM_WORLD} (MPI-1.3 4.1: "the group of processes that participate is the group of the communicator, and the
 * ranks are those of the communicator"; mpiJava 1.2 4.1: the collectives are methods of {@code Intracomm}): half of the processes (a split by parity), the same processes in reverse
 * order (by key and by group), a duplicate, a communicator of one process ({@code COMM_SELF}), all the processes but the last, and a {@code Cartcomm}. Every operation is run with every
 * root, and the result has to be in terms of the ranks of the communicator and not those of the world: the order of the processes in a reduction (checked with an operation that is not
 * commutative and gives the contribution of the first rank), the root of a broadcast, the blocks of a gather, the position of each process in a scan.
 */
@MpiProgram(np = {1, 2, 3, 5, 8}, timeoutSeconds = 90)
public class OtherCommunicators
{
    /** {@code inout = in}: associative and not commutative, so a reduction gives the contribution of the first rank only if the order is the one of the ranks */
    private static final User_function FIRST = new User_function()
    {
        @Override
        public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype) throws MPIException
        {
            System.arraycopy(invec, inoffset, inoutvec, inoutoffset, count);
        }
    };

    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);

        int n = MPI.COMM_WORLD.Size();
        int me = MPI.COMM_WORLD.Rank();
        Group world = MPI.COMM_WORLD.Group();
        Op first = new Op(FIRST, false);

        List<String> names = new ArrayList<>();
        List<Intracomm> comms = new ArrayList<>();
        List<int[]> members = new ArrayList<>();

        names.add("the processes of one parity");
        comms.add(MPI.COMM_WORLD.Split(me % 2, 0));
        members.add(Members.range(me % 2, n - 1, 2));

        names.add("the same processes in reverse order, by key");
        comms.add(MPI.COMM_WORLD.Split(0, n - me));
        members.add(Members.reversed(Members.all(n)));

        names.add("the same processes in reverse order, by group");
        comms.add(MPI.COMM_WORLD.Create(world.Incl(Members.reversed(Members.all(n)))));
        members.add(Members.reversed(Members.all(n)));

        names.add("a duplicate of a communicator in reverse order");
        comms.add((Intracomm) comms.get(2).clone());
        members.add(Members.reversed(Members.all(n)));

        names.add("COMM_SELF");
        comms.add((Intracomm) MPI.COMM_SELF);
        members.add(new int[] {me});

        names.add("all the processes but the last");
        comms.add(MPI.COMM_WORLD.Create(world.Incl(Members.all(Math.max(n - 1, 1)))));
        members.add(Members.all(Math.max(n - 1, 1)));

        names.add("a Cartcomm");
        comms.add(MPI.COMM_WORLD.Create_cart(new int[] {n}, new boolean[] {false}, false));
        members.add(Members.all(n));

        for(int c = 0; c < comms.size(); c++)
        {
            int[] mem = members.get(c);

            if(Members.indexOf(mem, me) == MPI.UNDEFINED)
            {
                Check.that(comms.get(c).Is_null(), names.get(c) + ": a process that is not a member has a communicator");
                continue;
            }

            operations(names.get(c), comms.get(c), mem, first);
        }

        Check.done();
        MPI.Finalize();
    }

    private static void operations(String what, Intracomm c, int[] mem, Op first) throws Exception
    {
        int k = c.Size();
        int r = c.Rank();

        Check.equal(mem.length, k, what + ": Size");
        Check.equal(Members.indexOf(mem, MPI.COMM_WORLD.Rank()), r, what + ": Rank");

        // The contribution of the process of rank i is i of the world plus one
        int[] value = new int[k];
        int total = 0;

        for(int i = 0; i < k; i++)
        {
            value[i] = mem[i] + 1;
            total += value[i];
        }

        int[] counts = new int[k], displs = new int[k];
        int sum = 0;

        for(int i = 0; i < k; i++)
        {
            counts[i] = i % 3;
            displs[i] = sum;
            sum += counts[i];
        }

        c.Barrier();

        for(int root = 0; root < k; root++)
        {
            String at = what + ", root " + root + ": ";

            int[] b = r == root ? new int[] {100 + root, mem[root]} : new int[2];

            c.Bcast(b, 0, 2, MPI.INT, root);
            Check.equal(new int[] {100 + root, mem[root]}, b, at + "Bcast");

            int[] gathered = new int[2 * k];
            int[] expectedGather = new int[2 * k];

            for(int i = 0; i < k; i++)
            {
                expectedGather[2 * i] = value[i];
                expectedGather[2 * i + 1] = value[i] * 10;
            }

            c.Gather(new int[] {value[r], value[r] * 10}, 0, 2, MPI.INT, gathered, 0, 2, MPI.INT, root);

            if(r == root)
                Check.equal(expectedGather, gathered, at + "Gather");

            int[] blocks = new int[sum], expectedBlocks = new int[sum], mine = new int[counts[r]];

            for(int i = 0; i < k; i++)
                for(int j = 0; j < counts[i]; j++)
                    expectedBlocks[displs[i] + j] = value[i] * 10 + j;

            int[] send = new int[counts[r]];

            for(int j = 0; j < send.length; j++)
                send[j] = value[r] * 10 + j;

            c.Gatherv(send, 0, counts[r], MPI.INT, blocks, 0, counts, displs, MPI.INT, root);

            if(r == root)
                Check.equal(expectedBlocks, blocks, at + "Gatherv");

            int[] scatterSource = new int[2 * k];

            for(int i = 0; i < k; i++)
            {
                scatterSource[2 * i] = mem[i] + root;
                scatterSource[2 * i + 1] = 7;
            }

            int[] part = new int[2];

            c.Scatter(r == root ? scatterSource : new int[2 * k], 0, 2, MPI.INT, part, 0, 2, MPI.INT, root);
            Check.equal(new int[] {mem[r] + root, 7}, part, at + "Scatter");

            int[] varied = new int[sum];

            for(int i = 0; i < k; i++)
                for(int j = 0; j < counts[i]; j++)
                    varied[displs[i] + j] = root * 1000 + i * 10 + j;

            int[] expectedVaried = new int[counts[r]];

            for(int j = 0; j < expectedVaried.length; j++)
                expectedVaried[j] = root * 1000 + r * 10 + j;

            int[] gotVaried = new int[counts[r]];

            c.Scatterv(r == root ? varied : new int[sum], 0, counts, displs, MPI.INT, gotVaried, 0, counts[r], MPI.INT, root);
            Check.equal(expectedVaried, gotVaried, at + "Scatterv");

            int[] reduced = new int[1];

            c.Reduce(new int[] {value[r]}, 0, reduced, 0, 1, MPI.INT, MPI.SUM, root);

            if(r == root)
                Check.equal(total, reduced[0], at + "Reduce with SUM");

            reduced[0] = 0;
            c.Reduce(new int[] {value[r]}, 0, reduced, 0, 1, MPI.INT, first, root);

            if(r == root)
                Check.equal(value[0], reduced[0], at + "Reduce with an operation that is not commutative: the contribution of the first rank");
        }

        String at = what + ": ";
        int[] all = new int[1];

        c.Allreduce(new int[] {value[r]}, 0, all, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(total, all[0], at + "Allreduce with SUM");
        c.Allreduce(new int[] {value[r]}, 0, all, 0, 1, MPI.INT, first);
        Check.equal(value[0], all[0], at + "Allreduce with an operation that is not commutative");

        int prefix = 0;

        for(int i = 0; i <= r; i++)
            prefix += value[i];

        int[] scanned = new int[1];

        c.Scan(new int[] {value[r]}, 0, scanned, 0, 1, MPI.INT, MPI.SUM);
        Check.equal(prefix, scanned[0], at + "Scan with SUM");
        c.Scan(new int[] {value[r]}, 0, scanned, 0, 1, MPI.INT, first);
        Check.equal(value[0], scanned[0], at + "Scan with an operation that is not commutative");

        int[] contribution = new int[k], ones = new int[k];

        for(int i = 0; i < k; i++)
        {
            contribution[i] = value[r] + i;
            ones[i] = 1;
        }

        int[] piece = new int[1];

        c.Reduce_scatter(contribution, 0, piece, 0, ones, MPI.INT, MPI.SUM);
        Check.equal(total + k * r, piece[0], at + "Reduce_scatter with SUM");
        c.Reduce_scatter(contribution, 0, piece, 0, ones, MPI.INT, first);
        Check.equal(value[0] + r, piece[0], at + "Reduce_scatter with an operation that is not commutative");

        int[] everyone = new int[k], expectedEveryone = new int[k];

        for(int i = 0; i < k; i++)
            expectedEveryone[i] = value[i];

        c.Allgather(new int[] {value[r]}, 0, 1, MPI.INT, everyone, 0, 1, MPI.INT);
        Check.equal(expectedEveryone, everyone, at + "Allgather");

        int[] blocks = new int[sum], expectedBlocks = new int[sum];

        for(int i = 0; i < k; i++)
            for(int j = 0; j < counts[i]; j++)
                expectedBlocks[displs[i] + j] = value[i] * 10 + j;

        int[] send = new int[counts[r]];

        for(int j = 0; j < send.length; j++)
            send[j] = value[r] * 10 + j;

        c.Allgatherv(send, 0, counts[r], MPI.INT, blocks, 0, counts, displs, MPI.INT);
        Check.equal(expectedBlocks, blocks, at + "Allgatherv");

        int[] out = new int[k], in = new int[k], expectedIn = new int[k];

        for(int j = 0; j < k; j++)
        {
            out[j] = mem[r] * 100 + j;
            expectedIn[j] = mem[j] * 100 + r;
        }

        c.Alltoall(out, 0, 1, MPI.INT, in, 0, 1, MPI.INT);
        Check.equal(expectedIn, in, at + "Alltoall");

        // Alltoallv: the process r sends (r + j) % 3 items to the process j
        int[] sendCounts = new int[k], sendDispls = new int[k], recvCounts = new int[k], recvDispls = new int[k];
        int sent = 0, received = 0;

        for(int j = 0; j < k; j++)
        {
            sendCounts[j] = (r + j) % 3;
            sendDispls[j] = sent;
            sent += sendCounts[j];
            recvCounts[j] = (j + r) % 3;
            recvDispls[j] = received;
            received += recvCounts[j];
        }

        int[] outV = new int[sent], inV = new int[received], expectedV = new int[received];

        for(int j = 0; j < k; j++)
            for(int t = 0; t < sendCounts[j]; t++)
                outV[sendDispls[j] + t] = mem[r] * 100 + j * 10 + t;

        for(int j = 0; j < k; j++)
            for(int t = 0; t < recvCounts[j]; t++)
                expectedV[recvDispls[j] + t] = mem[j] * 100 + r * 10 + t;

        c.Alltoallv(outV, 0, sendCounts, sendDispls, MPI.INT, inV, 0, recvCounts, recvDispls, MPI.INT);
        Check.equal(expectedV, inV, at + "Alltoallv");

        c.Barrier();
    }
}
