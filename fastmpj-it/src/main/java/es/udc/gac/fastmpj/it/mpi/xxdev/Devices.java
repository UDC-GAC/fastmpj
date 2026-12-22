package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * What the programs of the device layer share: they start the device that the runtime chose ({@code -dev}) and use it directly, without {@code mpi}, so
 * {@link Check#done()}, which ends with a barrier of {@code MPI.COMM_WORLD}, cannot be used: {@link #done()} does the same with the device, and
 * leaves it the way the harness expects (a run that ends with exit code 0 and the line {@code PASSED}).
 */
final class Devices
{
    /**
     * The context and tag that the barrier of {@link #done()} uses, away from those of the programs, which are small. They have to be
     * valid on every device: mpidev keeps each in 16 bits of the tag of MPI, so more than 32767 is an invalid tag.
     */
    private static final int END = 32_000;

    /** The programs use the contexts below this number, besides the one of {@link #done()} */
    private static final int CONTEXTS = 32;

    static Device device;
    static ProcessID[] pids;
    static int rank, size;

    private Devices()
    {}

    static void start(String[] args) throws XxDevException
    {
        device = Device.getDevice();
        pids = device.init(args);
        rank = device.id().getRank();
        size = pids.length;

        // Some devices need to know the contexts before the first message (Device.createContext): the ones that the programs use
        for(int context = 0; context < CONTEXTS; context++)
            device.createContext(context, pids);

        device.createContext(END, pids);
    }

    static ProcessID pid(int rank)
    {
        return pids[rank];
    }

    /** Every process tells rank 0 that it has finished, the device is shut down and rank 0 prints {@code PASSED <class>}. */
    static void done() throws XxDevException
    {
        Class<?> program = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).getCallerClass();
        byte[] token = {1};

        if(rank == 0)
            for(int i = 1; i < size; i++)
                device.recv(token, 0, 1, Device.ANY_PID, END, END);
        else
            device.send(token, 0, 1, pids[0], END, END);

        device.finish();

        if(rank == 0)
        {
            System.out.println("PASSED " + program.getName());
            System.out.flush();
        }
    }
}
