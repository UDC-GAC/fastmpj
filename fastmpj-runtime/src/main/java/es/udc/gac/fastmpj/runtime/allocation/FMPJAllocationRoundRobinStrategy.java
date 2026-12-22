package es.udc.gac.fastmpj.runtime.allocation;

import java.util.ArrayList;
import java.util.List;

/** Deals the processes out to the machines one by one, going round as many times as needed. */
public class FMPJAllocationRoundRobinStrategy implements FMPJAllocationStrategy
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

                ranks.get(i).add(rank++);
                hosts.add(machines.get(i).getName());
                np--;
            }
        }

        return new Allocation(machines, ranks, hosts);
    }
}
