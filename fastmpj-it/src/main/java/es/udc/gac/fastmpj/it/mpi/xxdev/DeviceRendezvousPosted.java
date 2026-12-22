package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/**
 * Messages of the same source, tag and context, large and small alternately, are received by receives that were all posted before the first wait: the first receive gets the first
 * message, the second the second, and so on ({@link DeviceRendezvousOrder#run}).
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousPosted
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        DeviceRendezvousOrder.run(2, true);
        Devices.done();
    }
}
