package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/**
 * As {@link DeviceTruncation}, with a message that is longer than the receive and large enough for the rendezvous protocol.
 */
// Not on mpidev: Open MPI 5.0.7 writes past the end of a receive buffer when a longer message is over the eager limit (checked with a program in C, with the
// pml ob1 over the btl sm with every single-copy mechanism), so the run corrupts memory and either ends at once or hangs until its timeout. It is a documented
// limit of mpidev, so this program stays off it unless Open MPI changes.
@MpiProgram(np = {2}, timeoutSeconds = 90, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV, MpiProgram.Device.IBVDEV})
public class DeviceTruncationLarge
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        DeviceTruncation.run(300_000);
        Devices.done();
    }
}
