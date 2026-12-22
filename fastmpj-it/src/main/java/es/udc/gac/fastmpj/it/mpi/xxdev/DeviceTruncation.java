package es.udc.gac.fastmpj.it.mpi.xxdev;

import java.util.Arrays;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * A message that is longer than the receive (MPI-1.3 3.2.5: it is an error, and the status says so) makes the receive fail with an {@code XxDevException}, by the blocking receive and by
 * the {@code itest} or {@code iwait} of the nonblocking one, and the device goes on working: the messages that follow are received, also those of the same source and tag. This program uses a
 * message of a few bytes; {@link DeviceTruncationLarge} uses one that needs the rendezvous protocol.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceTruncation
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        run(10);
        Devices.done();
    }

    static void run(int... sizes) throws Exception
    {
        Device device = Devices.device;

        for(int size : sizes)
        {
            if(Devices.rank == 0)
            {
                device.send(new int[size], 0, size, Devices.pid(1), 1, 1);
                device.send(new int[] {size, 2, 3}, 0, 3, Devices.pid(1), 1, 1);
                device.send(new int[size], 0, size, Devices.pid(1), 2, 1);
                device.send(new int[] {size, 5, 6}, 0, 3, Devices.pid(1), 2, 1);
                device.send(new int[size], 0, size, Devices.pid(1), 3, 1);
                device.send(new int[] {size, 8, 9}, 0, 3, Devices.pid(1), 3, 1);
            }
            else
            {
                String what = "a message of " + size + " ints";

                int[] guarded = guarded();

                try
                {
                    device.recv(guarded, 0, 4, Devices.pid(0), 1, 1);
                    Check.fail(what + " was received in a buffer of 4 by recv");
                }
                catch(XxDevException e)
                {
                    Check.that(e.getMessage() != null, what + ": the exception of recv has no message");
                }

                checkGuards(guarded, what + " that was truncated in recv");

                int[] next = new int[3];

                device.recv(next, 0, 3, Devices.pid(0), 1, 1);
                Check.equal(new int[] {size, 2, 3}, next, "the message after " + what + " that was truncated in recv");

                // The error is raised by irecv if the message has already arrived and by iwait if not: either is right
                guarded = guarded();

                Request request = null;

                try
                {
                    request = device.irecv(guarded, 0, 4, Devices.pid(0), 2, 1, null);
                    request.iwait();
                    Check.fail(what + " was received in a buffer of 4 by irecv");
                }
                catch(XxDevException e)
                {
                    Check.that(e.getMessage() != null, what + ": the exception of irecv or iwait has no message");
                }

                waitAgain(request);

                checkGuards(guarded, what + " that was truncated in irecv or iwait");

                device.recv(next, 0, 3, Devices.pid(0), 2, 1);
                Check.equal(new int[] {size, 5, 6}, next, "the message after " + what + " that was truncated in iwait");

                // A test that finds the message complete may raise the error itself, and then there is nothing to wait for; if it does not, the wait does
                guarded = guarded();

                request = null;

                try
                {
                    request = device.irecv(guarded, 0, 4, Devices.pid(0), 3, 1, null);

                    while(request.itest() == null)
                        Thread.yield();

                    request.iwait();
                    Check.fail(what + " was received in a buffer of 4 by irecv and itest");
                }
                catch(XxDevException e)
                {
                    Check.that(e.getMessage() != null, what + ": the exception of irecv, itest or iwait has no message");
                }

                waitAgain(request);

                checkGuards(guarded, what + " that was truncated in irecv, itest or iwait");

                device.recv(next, 0, 3, Devices.pid(0), 3, 1);
                Check.equal(new int[] {size, 8, 9}, next, "the message after " + what + " that was truncated in itest");
            }
        }
    }

    /**
     * The request has failed and is complete. Waiting for it again may raise the error again or not, but it must not wait for a message that is not coming (the native call has consumed
     * the request) nor end the process.
     */
    static void waitAgain(Request request)
    {
        if(request == null)
            return;

        try
        {
            request.iwait();
        }
        catch(XxDevException e)
        {
            // Either is right
        }
    }

    private static final int GUARD = -7;

    /** The receive uses the first 4 ints; the others are guards that a longer message must not touch (the array is the one of the program, nothing else protects what follows). */
    static int[] guarded()
    {
        int[] array = new int[12];

        Arrays.fill(array, 4, array.length, GUARD);
        return array;
    }

    static void checkGuards(int[] array, String what)
    {
        int[] guards = new int[array.length - 4];

        Arrays.fill(guards, GUARD);
        Check.equal(guards, Arrays.copyOfRange(array, 4, array.length), "what follows the receive of a message of " + what);
    }
}
