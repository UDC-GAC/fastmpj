package es.udc.gac.fastmpj.it.mpi.dtypes;

import java.lang.reflect.Array;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.Values;
import mpi.Datatype;
import mpi.MPI;
import mpi.MPIException;
import mpi.Status;

/** The checks of a datatype against its {@link Model}: its size and bounds, and what a message of it takes from a buffer and puts into one. */
final class Types
{
    private Types()
    {}

    /** {@code Size}, {@code Lb}, {@code Ub} and {@code Extent} (mpiJava 1.2, 3.12). */
    static void bounds(String what, Datatype type, Model model) throws MPIException
    {
        Check.equal(model.size(), type.Size(), what + ": Size");
        Check.equal(model.lb(), type.Lb(), what + ": Lb");
        Check.equal(model.ub(), type.Ub(), what + ": Ub");
        Check.equal(model.extent(), type.Extent(), what + ": Extent");
    }

    /**
     * Rank 0 sends {@code count} items of {@code type} to rank 1, which receives them as basic elements: the ones that the type picks from the
     * array, in the order of its displacements and one extent apart for each item. Then rank 0 sends the elements as they are and rank 1 receives
     * {@code count} items of {@code type}: they land where the type says and the rest of the array is as it was. Both need the same number of
     * processes in {@code COMM_WORLD} (at least 2); the others do nothing.
     */
    static void transfer(String what, Datatype type, Model model, Datatype base, int count) throws MPIException
    {
        int rank = MPI.COMM_WORLD.Rank();

        if(rank > 1)
            return;

        int extent = model.extent(), size = model.size();
        int offset = Math.max(0, -model.minDisp()) + 3;
        int span = offset + Math.max(0, count - 1) * Math.max(extent, 0) + model.maxDisp() + 4;
        String text = what + " with " + count + " items of " + Values.name(base);

        Object source = Values.make(base, span, 5);
        Object flat = Values.make(base, count * size, 9);

        if(rank == 0)
        {
            MPI.COMM_WORLD.Send(source, offset, count, type, 1, 1);
            MPI.COMM_WORLD.Send(flat, 0, count * size, base, 1, 2);

            return;
        }

        Object got = Values.blank(base, count * size + 2);
        Status status = MPI.COMM_WORLD.Recv(got, 0, count * size + 2, base, 0, 1);

        Check.equal(count * size, status.Get_elements(base), text + ": the elements that the message has");

        for(int i = 0; i < count; i++)
            for(int j = 0; j < size; j++)
                Values.equal(base, source, offset + i * extent + model.disps[j], got, i * size + j, 1, text + ": the element " + j + " of the item " + i + " that was sent");

        Object into = Values.blank(base, span);
        Object expected = Values.blank(base, span);

        for(int i = 0; i < count; i++)
            for(int j = 0; j < size; j++)
                Array.set(expected, offset + i * extent + model.disps[j], Array.get(flat, i * size + j));

        status = MPI.COMM_WORLD.Recv(into, offset, count, type, 0, 2);
        Values.equal(base, expected, 0, into, 0, span, text + ": what a receive of the type leaves in the array");
        Check.equal(count * size, status.Get_elements(type), text + ": Get_elements of the receive");
        Check.equal(count, status.Get_count(type), text + ": Get_count of the receive");
    }
}
