package es.udc.gac.fastmpj.it.harness.sample;

import es.udc.gac.fastmpj.it.mpi.MpiProgram;

/** A program that is also run with each algorithm of a collective forced. */
@MpiProgram(np = {2, 4}, algorithms = {@MpiProgram.Algorithms(operation = "bcast", values = {1, 3}),
        @MpiProgram.Algorithms(operation = "gather", values = {12}, np = {3}, devices = {MpiProgram.Device.NIODEV, MpiProgram.Device.SMDEV})})
public class Sweeping
{
    public static void main(String[] args)
    {}
}
