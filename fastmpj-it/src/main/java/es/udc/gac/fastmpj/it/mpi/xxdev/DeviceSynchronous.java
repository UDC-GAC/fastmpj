package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.Request;

/**
 * The synchronous sends ({@code ssend} and {@code issend}, MPI-1.3 3.4): they complete only when the receive has been posted. The receiver waits before it posts it, and the sender
 * checks that a message of a few bytes, which a standard send would have taken at once, is not complete (and that the call of the blocking one does not return) until then.
 */
@MpiProgram(np = {2})
public class DeviceSynchronous
{
    private static final int WAIT = 1000;

    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        Device device = Devices.device;

        if(Devices.rank == 0)
        {
            byte[] data = {1, 2, 3, 4};
            Request request = device.issend(data, 0, 4, Devices.pid(1), 1, 1);

            Thread.sleep(WAIT / 3);
            Check.that(request.itest() == null, "issend was complete before the receive was posted");
            request.iwait();

            long start = System.nanoTime();

            device.ssend(data, 0, 4, Devices.pid(1), 2, 1);

            long milliseconds = (System.nanoTime() - start) / 1_000_000;

            Check.that(milliseconds >= WAIT / 2, "ssend returned after " + milliseconds + " ms, before the receive was posted");
        }
        else
        {
            byte[] got = new byte[4];

            Thread.sleep(WAIT);
            device.recv(got, 0, 4, Devices.pid(0), 1, 1);
            Check.equal(new byte[] {1, 2, 3, 4}, got, "the message of issend");

            Thread.sleep(WAIT);
            device.recv(got, 0, 4, Devices.pid(0), 2, 1);
            Check.equal(new byte[] {1, 2, 3, 4}, got, "the message of ssend");
        }

        Devices.done();
    }
}
