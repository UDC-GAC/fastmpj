package es.udc.gac.fastmpj.it.harness.sample;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/** A program with a manifest, for the tests of the discovery. */
@MpiProgram(np = {2, 4}, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV, MpiProgram.Device.IBVDEV})
public class Annotated
{
    public static void main(String[] args)
    {}
}
