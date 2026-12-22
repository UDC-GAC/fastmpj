package es.udc.gac.fastmpj.it.mpi.pt2pt;

import java.util.HashSet;
import java.util.Set;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.MPI;
import mpi.Request;
import mpi.Status;

/**
 * Completion of several nonblocking operations (MPI-1.1 3.7.5): rank 0 receives one message from each other rank, and
 * each of them sends it after sleeping 150 ms times its rank. Before anything has arrived {@code Testany} and
 * {@code Testall} return {@code null} and {@code Testsome} an empty array (it has active requests, none has completed), and no request changes; {@code Waitany}
 * returns the first request that completes with its index; {@code Waitsome} returns the ones that complete, each once,
 * and {@code null} when none is active, as {@code Testsome} does; {@code Waitany} and {@code Testany} return a status whose index is {@code MPI.UNDEFINED} when none is active; {@code Waitall} and {@code Testall} return a status per request and leave
 * them inactive, with a {@code null} for the ones that already were.
 */
@MpiProgram(np = {3, 4}, timeoutSeconds = 90)
public class WaitTestMany
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(3, 4);

        int rank = MPI.COMM_WORLD.Rank();
        int size = MPI.COMM_WORLD.Size();
        int others = size - 1;

        if(rank != 0)
        {
            Thread.sleep(150L * rank);
            MPI.COMM_WORLD.Send(new int[] {rank}, 0, 1, MPI.INT, 0, rank);

            // Second and third rounds: the messages are sent at once
            MPI.COMM_WORLD.Send(new int[] {10 * rank}, 0, 1, MPI.INT, 0, rank);
            MPI.COMM_WORLD.Send(new int[] {100 * rank}, 0, 1, MPI.INT, 0, rank);
        }
        else
        {
            int[][] values = new int[others][1];
            Request[] requests = new Request[others];

            for(int i = 0; i < others; i++)
                requests[i] = MPI.COMM_WORLD.Irecv(values[i], 0, 1, MPI.INT, i + 1, i + 1);

            // Nothing has arrived: rank 1 sleeps 150 ms
            Check.that(Request.Testany(requests) == null, "Testany returned a status before any message was sent");
            Check.that(Request.Testall(requests) == null, "Testall returned statuses before the messages were sent");
            Check.equal(0L, Request.Testsome(requests).length, "number of statuses that Testsome returned before any message was sent");

            for(int i = 0; i < others; i++)
                Check.that(!requests[i].Is_null(), "request " + i + " is inactive but nothing completed");

            // The first one is the one of rank 1
            Status first = Request.Waitany(requests);

            Check.equal(0L, first.index, "index of the first request that completed");
            Check.equal(1L, first.source, "source of the first request that completed");
            Check.equal(1L, values[0][0], "value of the first message");
            Check.that(requests[0].Is_null(), "the request that Waitany returned is not inactive");

            // The rest, in as many calls as they need, each one once
            Set<Integer> done = new HashSet<>();
            done.add(0);

            while(done.size() < others)
            {
                Status[] some = Request.Waitsome(requests);

                Check.that(some != null && some.length >= 1, "Waitsome returned no status although requests are active");

                for(Status status : some)
                {
                    Check.that(status.index >= 1 && status.index < others, "index " + status.index + " is not one of the active requests");
                    Check.that(done.add(status.index), "Waitsome returned request " + status.index + " twice");
                    Check.equal(status.index + 1, status.source, "source of request " + status.index);
                    Check.equal(status.index + 1, values[status.index][0], "value of request " + status.index);
                    Check.that(requests[status.index].Is_null(), "request " + status.index + " is not inactive after Waitsome");
                }
            }

            // Nothing is active now
            Check.that(Request.Waitsome(requests) == null, "Waitsome with no active request did not return null");
            Check.that(Request.Testsome(requests) == null, "Testsome with no active request did not return null (MPI-1.3 3.7.5: outcount is MPI_UNDEFINED, not 0)");
            Check.that(Request.Testsome(new Request[] {null, null}) == null, "Testsome with only null requests did not return null");
            Check.that(Request.Testsome(new Request[0]) == null, "Testsome with an empty array did not return null");
            Check.equal(MPI.UNDEFINED, Request.Waitany(requests).index, "index that Waitany returns when no request is active");
            Status noneActive = Request.Testany(requests);

            Check.that(noneActive != null && noneActive.index == MPI.UNDEFINED, "Testany with no active request did not return a status with the index MPI.UNDEFINED (mpiJava 1.2 3.7)");

            // The fields of a status are public (mpiJava 1.2 8.6): a program that changes those of an empty status must not change the next one
            noneActive.index = 0;
            noneActive.source = 0;
            noneActive.tag = 0;

            for(Status empty : new Status[] {Request.Waitany(requests), Request.Testany(requests), requests[0].Wait(), requests[0].Test(), requests[0].Get_status()})
            {
                Check.that(empty != noneActive, "two empty statuses are the same object");
                Check.that(empty.index == MPI.UNDEFINED && empty.source == MPI.ANY_SOURCE && empty.tag == MPI.ANY_TAG,
                        "an empty status has index " + empty.index + ", source " + empty.source + " and tag " + empty.tag + " (MPI-1.3 3.7.3: MPI_ANY_SOURCE and MPI_ANY_TAG)");
            }

            Status[] none = Request.Waitall(requests);

            Check.equal(others, none.length, "length of the result of Waitall");

            for(int i = 0; i < others; i++)
                Check.that(none[i] == null, "status of the inactive request " + i + " in Waitall is not null");

            // Second round: Waitall on active requests, all at once
            int[][] second = new int[others][1];

            for(int i = 0; i < others; i++)
                requests[i] = MPI.COMM_WORLD.Irecv(second[i], 0, 1, MPI.INT, i + 1, i + 1);

            Status[] all = Request.Waitall(requests);

            Check.equal(others, all.length, "length of the result of Waitall");

            for(int i = 0; i < others; i++)
            {
                Check.that(all[i] != null, "Waitall returned no status for request " + i);
                Check.equal(i + 1, all[i].source, "source of request " + i + " in Waitall");
                Check.equal(10 * (i + 1), second[i][0], "value of request " + i + " in Waitall");
                Check.that(requests[i].Is_null(), "request " + i + " is not inactive after Waitall");
            }

            // Third round: Testall until all of them have completed
            int[][] third = new int[others][1];

            for(int i = 0; i < others; i++)
                requests[i] = MPI.COMM_WORLD.Irecv(third[i], 0, 1, MPI.INT, i + 1, i + 1);

            Status[] statuses = null;
            long deadline = System.nanoTime() + 30_000_000_000L;

            while(statuses == null && System.nanoTime() < deadline)
                statuses = Request.Testall(requests);

            Check.that(statuses != null, "Testall never returned although all the messages were sent");

            for(int i = 0; i < others; i++)
            {
                Check.equal(100 * (i + 1), third[i][0], "value of request " + i + " in Testall");
                Check.that(requests[i].Is_null(), "request " + i + " is not inactive after Testall");
            }
        }

        Check.done();
        MPI.Finalize();
    }
}
