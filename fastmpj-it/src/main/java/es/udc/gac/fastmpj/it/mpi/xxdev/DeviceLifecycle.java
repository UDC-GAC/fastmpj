package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.MpiProgram;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * Starting a device ({@code Device.getDevice}, {@code init}, {@code id}, {@code getDeviceName}, {@code getThreadLevelSupport}, {@code finish}): {@code init} returns one
 * {@code ProcessID} for each process of the job, in the order of their ranks, and {@code id} is that of the caller; the level of thread support is one of the four
 * that are defined; a name that is not a device is an error that says so.
 */
@MpiProgram(np = {1, 2, 4})
public class DeviceLifecycle
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);

        int n = Devices.size;
        int me = Devices.rank;

        Check.that(n >= 1, "init returned no process");
        Check.that(me >= 0 && me < n, "the rank " + me + " is not in [0, " + n + ")");

        for(int i = 0; i < n; i++)
        {
            Check.that(Devices.pids[i] != null, "the process id of the rank " + i + " is null");
            Check.equal(i, Devices.pids[i].getRank(), "the rank of the process id in the position " + i);
        }

        Check.that(Devices.device.id().equals(Devices.pids[me]), "id() is not the process id of the rank " + me);
        Check.equal(Integer.toString(me), Devices.device.id().toString(), "the text of the process id");
        Check.that(Devices.pids[0].equals(new ProcessID(0)) && !Devices.pids[0].equals(new ProcessID(1)) && !Devices.pids[0].equals(null), "equals of ProcessID");

        String name = Devices.device.getDeviceName();

        Check.that(name != null && !name.isEmpty(), "the name of the device is empty");

        int level = Devices.device.getThreadLevelSupport();

        Check.that(level >= Device.THREAD_SINGLE && level <= Device.THREAD_MULTIPLE, "the level of thread support is " + level);

        try
        {
            Device.newInstance("nosuchdev");
            Check.fail("a device that does not exist was created");
        }
        catch(XxDevException e)
        {
            Check.that(e.getMessage() != null && e.getMessage().contains("nosuchdev"), "the error for a device that does not exist does not say which: " + e.getMessage());
        }

        Devices.done();
    }
}
