package es.udc.gac.fastmpj.runtime.allocation;

import java.util.List;

/** A way of placing the ranks of a job on the machines. It has no state: every call is independent of the others. */
public interface FMPJAllocationStrategy
{
    /** Places {@code nprocs} ranks on the machines; neither the machines nor the strategy change. */
    Allocation allocate(int nprocs, List<FMPJMachine> machines);
}
