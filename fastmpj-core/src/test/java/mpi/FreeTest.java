package mpi;

import es.udc.gac.fastmpj.xxdev.ProcessID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The operations that free a datatype, a group or an operation ({@code MPI_TYPE_FREE}, {@code MPI_GROUP_FREE}, {@code MPI_OP_FREE}): the object lets go of what it holds. */
class FreeTest
{
    @Test
    void freeingADerivedDatatypeClearsItsNameAndLetsGoOfItsBaseType()
    {
        DerivedDatatype type = (DerivedDatatype) Datatype.Contiguous(2, MPI.INT);

        type.Set_name("pair");
        assertNotNull(type.getBaseType());

        type.finalize();

        assertNull(type.getName());
        assertNull(type.getBaseType());
    }

    @Test
    void freeingAGroupLetsGoOfItsProcesses()
    {
        Group group = new Group(new ProcessID[] { new ProcessID(0), new ProcessID(1) }, 0);

        assertEquals(2, group.getPids().length);

        group.finalize();

        assertNull(group.getPids());
    }

    @Test
    void freeingAnOperationIsAllowed()
    {
        Op op = new Op(new User_function()
        {
            @Override
            public void Call(Object invec, int inoffset, Object inoutvec, int inoutoffset, int count, Datatype datatype)
            {
            }
        }, true);

        assertDoesNotThrow(op::finalize);
    }
}
