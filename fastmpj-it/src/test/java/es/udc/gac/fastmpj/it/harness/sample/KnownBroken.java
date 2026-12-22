package es.udc.gac.fastmpj.it.harness.sample;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/** A program that checks something that is known to be broken. */
@MpiProgram(np = 2, devices = MpiProgram.Device.NIODEV, knownFailure = "Datatype.Vector is not implemented")
public class KnownBroken
{
    public static void main(String[] args)
    {}
}
