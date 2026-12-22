package es.udc.gac.fastmpj.it.harness.sample;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/** A program that checks something that is known to be broken. */
@MpiProgram(np = 2, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.MPIDEV}, knownFailures = @MpiProgram.Failure(device = MpiProgram.Device.MPIDEV, reason = "the context travels in the tag"))
public class BrokenOnMpidev
{
    public static void main(String[] args)
    {}
}
