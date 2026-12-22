package es.udc.gac.fastmpj.it.mpi.pt2pt;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import mpi.Datatype;
import mpi.MPI;
import mpi.Request;

/**
 * Freeing a request that is active (mpiJava 1.2 3.7: {@code Free} sets the request to be void; MPI-1.3 3.7.3: the communication that it stands for completes normally). Rank 1 posts receives with {@code Irecv}
 * and frees them at once, with a basic type, with a derived type whose items are not consecutive (the elements go to the positions of the type, in an array that starts at an offset) and with a
 * derived type of objects; rank 0 sends the messages afterwards. Nobody tests the freed requests, so the data has to arrive without them: the receive of a basic type is done by the device, and the
 * elements of a receive of a derived type are put in place by the next call of the library that completes a communication. The last message that rank 0 sends is a send that it frees with
 * {@code Isend}, and it is the one that rank 1 receives (with {@code Recv}) before it looks at the buffers of the freed receives: the messages that were sent before it have arrived by then.
 */
@MpiProgram(np = {2}, timeoutSeconds = 60)
public class RequestFree
{
    public static void main(String[] args) throws Exception
    {
        MPI.Init(args);
        Check.processes(2);

        int rank = MPI.COMM_WORLD.Rank();
        Datatype ints = Datatype.Vector(2, 1, 2, MPI.INT), objects = Datatype.Vector(2, 1, 2, MPI.OBJECT);

        ints.Commit();
        objects.Commit();

        if(rank == 1)
        {
            int[] dense = new int[4], sparse = new int[4], shifted = new int[5];
            Object[] objs = new Object[4];

            Request[] freed = {MPI.COMM_WORLD.Irecv(dense, 0, 2, MPI.INT, 0, 1), MPI.COMM_WORLD.Irecv(sparse, 0, 1, ints, 0, 2), MPI.COMM_WORLD.Irecv(shifted, 1, 1, ints, 0, 3),
                    MPI.COMM_WORLD.Irecv(objs, 0, 1, objects, 0, 4)};

            for(Request request : freed)
            {
                request.Free();
                Check.that(request.Is_null(), "a freed request is not void");
            }

            MPI.COMM_WORLD.Barrier();

            int[] sent = new int[2];

            MPI.COMM_WORLD.Recv(sent, 0, 2, MPI.INT, 0, 5);
            Check.equal(new int[] {7, 8}, sent, "the message of a send that was freed");
            Check.equal(new int[] {11, 22, 0, 0}, dense, "a basic type, received into a request that was freed");
            Check.equal(new int[] {1, 0, 2, 0}, sparse, "a derived type, received into a request that was freed");
            Check.equal(new int[] {0, 5, 0, 6, 0}, shifted, "a derived type at an offset, received into a request that was freed");
            Check.equal(new Object[] {"a", null, "b", null}, objs, "a derived type of objects, received into a request that was freed");

            // The calls that complete another request see to the freed receives too: a Wait, and a loop of Test
            int[] viaWait = new int[4], viaTest = new int[4], other = new int[1];

            MPI.COMM_WORLD.Irecv(viaWait, 0, 1, ints, 0, 6).Free();
            MPI.COMM_WORLD.Irecv(viaTest, 0, 1, ints, 0, 8).Free();
            MPI.COMM_WORLD.Barrier();

            MPI.COMM_WORLD.Irecv(other, 0, 1, MPI.INT, 0, 7).Wait();
            Check.equal(new int[] {3, 0, 4, 0}, viaWait, "a derived type, received into a request that was freed, after a Wait of another request");

            // A Test that completes nothing sees to them as well: the request that is tested has no message until rank 1 has seen the data of the freed receive
            Request later = MPI.COMM_WORLD.Irecv(other, 0, 1, MPI.INT, 0, 9);
            long limit = System.nanoTime() + 10_000_000_000L;

            while(viaTest[0] == 0 && System.nanoTime() < limit)
            {
                Check.that(later.Test() == null, "the request that has no message completed");
                Thread.sleep(1);
            }

            Check.equal(new int[] {5, 0, 6, 0}, viaTest, "a derived type, received into a request that was freed, after a Test that completed nothing");
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 0, 10);
            later.Wait();

            // Free sees to a message that has arrived already
            int[] early = new int[4];

            while(MPI.COMM_WORLD.Iprobe(0, 11) == null)
                Thread.sleep(1);

            MPI.COMM_WORLD.Irecv(early, 0, 1, ints, 0, 11).Free();
            Check.equal(new int[] {7, 0, 8, 0}, early, "a derived type, received into a request that was freed after its message had arrived");
        }
        else
        {
            MPI.COMM_WORLD.Barrier();
            MPI.COMM_WORLD.Send(new int[] {11, 22}, 0, 2, MPI.INT, 1, 1);
            MPI.COMM_WORLD.Send(new int[] {1, 2}, 0, 2, MPI.INT, 1, 2);
            MPI.COMM_WORLD.Send(new int[] {5, 6}, 0, 2, MPI.INT, 1, 3);
            MPI.COMM_WORLD.Send(new Object[] {"a", "b"}, 0, 2, MPI.OBJECT, 1, 4);

            Request send = MPI.COMM_WORLD.Isend(new int[] {7, 8}, 0, 2, MPI.INT, 1, 5);

            send.Free();
            Check.that(send.Is_null(), "a freed send is not void");

            MPI.COMM_WORLD.Barrier();
            MPI.COMM_WORLD.Send(new int[] {3, 4}, 0, 2, MPI.INT, 1, 6);
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 1, 7);
            MPI.COMM_WORLD.Send(new int[] {5, 6}, 0, 2, MPI.INT, 1, 8);
            MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, 10);
            MPI.COMM_WORLD.Send(new int[] {1}, 0, 1, MPI.INT, 1, 9);
            MPI.COMM_WORLD.Send(new int[] {7, 8}, 0, 2, MPI.INT, 1, 11);
        }

        Check.done();
        MPI.Finalize();
    }
}
