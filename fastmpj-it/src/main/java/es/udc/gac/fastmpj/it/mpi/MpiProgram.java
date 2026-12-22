package es.udc.gac.fastmpj.it.mpi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The manifest of an MPI program of the test suite: how the harness runs it and what it expects. Every program
 * (a class with a {@code main} under {@code es.udc.gac.fastmpj.it.mpi}) has one, and the build fails if one does
 * not: the number of processes lives next to the code that needs it, and cannot be forgotten or out of date.
 *
 * <p>The programs check MPI semantics, which are the same on every device, so by default a program runs on all
 * of them (the harness runs only the devices that are enabled, see {@code fastmpj.it.devices}).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface MpiProgram
{
    /** The devices of the runtime that a program can be run with. */
    enum Device
    {
        NIODEV("niodev"), SMDEV("smdev"), IBVDEV("ibvdev"), MPIDEV("mpidev");

        private final String id;

        Device(String id)
        {
            this.id = id;
        }

        /** The name that {@code fmpjrun -dev} takes. */
        public String id()
        {
            return id;
        }

        public static Device of(String id)
        {
            for(Device device : values())
                if(device.id.equals(id))
                    return device;

            throw new IllegalArgumentException("Unknown device <" + id + ">: it has to be one of niodev, smdev, ibvdev or mpidev");
        }
    }

    /** A failure that is known on one device only: the program is right and passes on the others. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface Failure
    {
        Device device();

        /** As {@link MpiProgram#knownFailure()}: what is wrong. */
        String reason();
    }

    /**
     * The algorithms of a collective that are forced, one run each (besides the runs with the algorithm that the library
     * chooses), by writing {@code conf/collectives.properties} before the run: every process count and message size would
     * otherwise reach only the algorithms that the table of that file selects.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @interface Algorithms
    {
        /** The collective as {@code collectives.properties} names it: {@code bcast}, {@code gather}, {@code reducescatter}... */
        String operation();

        /** The numbers that the file gives to its algorithms. */
        int[] values();

        /** The numbers of processes of these runs. */
        int[] np() default {3, 4};

        /** The devices of these runs: the algorithms are the same Java code on every device, so by default only the first one. */
        Device[] devices() default {Device.NIODEV};
    }

    /** The numbers of processes that the program is run with, one run each (a program that needs exactly 4 says {@code {4}}). */
    int[] np();

    /** The runs with a forced algorithm of a collective. */
    Algorithms[] algorithms() default {};

    /** The program is killed and the run fails if it takes longer. */
    int timeoutSeconds() default 60;

    /** The devices that the program is run with. */
    Device[] devices() default {Device.NIODEV, Device.SMDEV, Device.IBVDEV, Device.MPIDEV};

    /** The exit code of the job: 0 if the program finishes ({@link Check#done()}), or the one that it ends the job with (for example with {@code Abort}). */
    int exitCode() default 0;

    /**
     * If it is not empty, the program checks something that is known to be broken or not implemented: what is
     * wrong, for example {@code "Datatype.Vector is not implemented"}. While the program
     * fails the run is reported as skipped with that reason; when it passes the build fails to ask for this to be
     * removed, so that a fixed problem cannot go unnoticed.
     */
    String knownFailure() default "";

    /** As {@link #knownFailure()}, for the runs of the devices that fail while the others pass. */
    Failure[] knownFailures() default {};
}
