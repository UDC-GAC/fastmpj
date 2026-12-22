package es.udc.gac.fastmpj.it.mpi.xxdev;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/**
 * Two receives are posted and the second is waited for first. The first message is large and the second is small and is sent when the first one is complete, so the end of the
 * rendezvous of the first is already there when the second receive looks for its message, which is not that end ({@link DeviceRendezvousOrder#reversed}). It is a program of its
 * own, as {@link DeviceRendezvousReversed}, so that each case runs in a job that starts clean.
 */
@MpiProgram(np = {2}, timeoutSeconds = 90)
public class DeviceRendezvousSmallBetween
{
    public static void main(String[] args) throws Exception
    {
        Devices.start(args);
        DeviceRendezvousOrder.reversed(3, false);
        Devices.done();
    }
}
