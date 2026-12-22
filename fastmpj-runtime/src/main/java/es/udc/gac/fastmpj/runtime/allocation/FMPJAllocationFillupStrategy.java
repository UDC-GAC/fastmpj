package es.udc.gac.fastmpj.runtime.allocation;

import java.util.ArrayList;
import java.util.List;

/** Fills the slots of each machine before moving to the next one; when they are all used, adds one process at a time. */
public class FMPJAllocationFillupStrategy implements FMPJAllocationStrategy
{
    @Override
    public Allocation allocate(int nprocs, List<FMPJMachine> machines)
    {
        List<List<Integer>> ranks = new ArrayList<>();
        List<String> hosts = new ArrayList<>();
        int rank = 0;
        int np = nprocs;

        for(int i = 0; i < machines.size(); i++)
            ranks.add(new ArrayList<>());

        while(np > 0)
        {
            for(int i = 0; i < machines.size(); i++)
            {
                if(np == 0)
                    break;

                FMPJMachine machine = machines.get(i);
                List<Integer> placed = ranks.get(i);
                int n;

                if(placed.isEmpty() && machine.getSlots() < np)
                    n = machine.getSlots();
                else if(!placed.isEmpty())
                    n = 1;
                else
                    n = np;

                for(int j = 0; j < n; j++)
                {
                    placed.add(rank++);
                    hosts.add(machine.getName());
                    np--;
                }
            }
        }

        return new Allocation(machines, ranks, hosts);
    }
}
