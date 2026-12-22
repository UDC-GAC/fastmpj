/**
 * The FastMPJ implementation of the MPI message-passing API for Java, following the mpiJava 1.2 specification
 * (the Java binding of MPI-1.1, with the clarifications of MPI-1.3).
 * <p>
 * A program calls {@link mpi.MPI#Init(String[])}, uses the world communicator {@link mpi.MPI#COMM_WORLD} and
 * ends with {@link mpi.MPI#Finalize()}. It is run with {@code fmpjrun} or {@code fmpjexec}, which start one
 * process per rank. The classes {@link mpi.Comm}, {@link mpi.Intracomm}, {@link mpi.Intercomm},
 * {@link mpi.Cartcomm} and {@link mpi.Graphcomm} hold the communication operations, and the errors are
 * subclasses of {@link mpi.MPIException}.
 */
package mpi;
