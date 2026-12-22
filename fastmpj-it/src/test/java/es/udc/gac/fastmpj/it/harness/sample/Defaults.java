package es.udc.gac.fastmpj.it.harness.sample;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/** A manifest with nothing but the number of processes: everything else is the default. */
@MpiProgram(np = 1)
public class Defaults
{
    public static void main(String[] args)
    {}
}
