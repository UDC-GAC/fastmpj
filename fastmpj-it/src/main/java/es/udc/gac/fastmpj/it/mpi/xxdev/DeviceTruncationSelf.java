package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * As {@link DeviceTruncation}, with a process that sends the message to itself, which some devices do without the network: the message is longer than the receive, the
 * receive fails, what does not fit is never written past the buffer, and the device goes on working. It is done with the send before the receive (the receive finds the
 * message that is waiting) and with the receive before the send (the send finds the receive that is posted), the latter also with the blocking sends.
 */
// Not on mpidev: Open MPI 5.0.7 does not report the truncation of a message that a process sends to itself when the receive was posted first
@MpiProgram(np = {1, 2}, timeoutSeconds = 90, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV, MpiProgram.Device.IBVDEV})
public class DeviceTruncationSelf
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        run(10);
        run(300_000);
        Devices.done();
    }

    static void run(int size) throws Exception
    {
        Device device = Devices.device;
        ProcessID self = Devices.pid(Devices.rank);
        String what = "a message of " + size + " ints to itself";

        Request longSent = device.isend(new int[size], 0, size, self, 1, 1);
        Request shortSent = device.isend(new int[] {size, 2, 3}, 0, 3, self, 1, 1);

        int[] guarded = DeviceTruncation.guarded();

        try
        {
            device.recv(guarded, 0, 4, self, 1, 1);
            Check.fail(what + " was received in a buffer of 4 by recv");
        }
        catch(XxDevException e)
        {
            Check.that(e.getMessage() != null, what + ": the exception of recv has no message");
        }

        DeviceTruncation.checkGuards(guarded, what + " that was truncated in recv");

        int[] next = new int[3];

        device.recv(next, 0, 3, self, 1, 1);
        Check.equal(new int[] {size, 2, 3}, next, "the message after " + what + " that was truncated in recv");
        longSent.iwait();
        shortSent.iwait();

        guarded = DeviceTruncation.guarded();

        Request posted = device.irecv(guarded, 0, 4, self, 2, 1, null);
        longSent = device.isend(new int[size], 0, size, self, 2, 1);

        try
        {
            posted.iwait();
            Check.fail(what + " was received in a buffer of 4 by irecv");
        }
        catch(XxDevException e)
        {
            Check.that(e.getMessage() != null, what + ": the exception of iwait has no message");
        }

        DeviceTruncation.checkGuards(guarded, what + " that was truncated in iwait");

        // The send is polled with itest, so that the test of a send to the process itself is covered as well
        while(longSent.itest() == null)
            Thread.yield();

        shortSent = device.isend(new int[] {size, 5, 6}, 0, 3, self, 2, 1);
        device.recv(next, 0, 3, self, 2, 1);
        Check.equal(new int[] {size, 5, 6}, next, "the message after " + what + " that was truncated in iwait");
        shortSent.iwait();

        // Blocking sends, which a receive that is already posted lets complete
        for(int tag = 3; tag <= 4; tag++)
        {
            String send = tag == 3 ? "send" : "ssend";

            guarded = DeviceTruncation.guarded();
            posted = device.irecv(guarded, 0, 4, self, tag, 1, null);

            if(tag == 3)
                device.send(new int[size], 0, size, self, tag, 1);
            else
                device.ssend(new int[size], 0, size, self, tag, 1);

            try
            {
                posted.iwait();
                Check.fail(what + " sent by " + send + " was received in a buffer of 4 by irecv");
            }
            catch(XxDevException e)
            {
                Check.that(e.getMessage() != null, what + " sent by " + send + ": the exception of iwait has no message");
            }

            DeviceTruncation.checkGuards(guarded, what + " sent by " + send + " that was truncated in iwait");

            shortSent = device.isend(new int[] {size, 7, 8}, 0, 3, self, tag, 1);
            device.recv(next, 0, 3, self, tag, 1);
            Check.equal(new int[] {size, 7, 8}, next, "the message after " + what + " sent by " + send + " that was truncated");
            shortSent.iwait();
        }
    }
}
