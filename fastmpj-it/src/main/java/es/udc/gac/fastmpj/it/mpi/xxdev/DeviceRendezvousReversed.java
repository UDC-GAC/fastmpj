package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/**
 * Two large messages of the same source, tag and context are sent without waiting for each other, and their two receives are posted before the first wait, which is the one of the
 * second: each receive has to take the end of its own rendezvous, whatever the order of the waits ({@link DeviceRendezvousOrder#reversed}).
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousReversed
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        DeviceRendezvousOrder.reversed(4, true);
        Devices.done();
    }
}
