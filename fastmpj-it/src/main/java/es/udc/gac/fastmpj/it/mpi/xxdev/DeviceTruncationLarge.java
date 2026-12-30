package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/**
 * As {@link DeviceTruncation}, with a message that is longer than the receive and large enough for the rendezvous protocol.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceTruncationLarge
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        DeviceTruncation.run(300_000);
        Devices.done();
    }
}
