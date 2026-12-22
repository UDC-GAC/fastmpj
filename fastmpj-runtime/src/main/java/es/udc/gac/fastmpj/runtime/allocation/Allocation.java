package es.udc.gac.fastmpj.runtime.allocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** Where the ranks of a job run: the result of an {@link FMPJAllocationStrategy}, which never changes. */
public final class Allocation
{
    /** A machine of the allocation and the ranks that run on it, none if it was not used. */
    public static final class Node
    {
        private final FMPJMachine machine;
        private final int[] ranks;

        Node(FMPJMachine machine, List<Integer> ranks)
        {
            // The slots can change in the machine, but the allocation was made with these
            this.machine = new FMPJMachine(machine.getName(), machine.getSlots());
            this.ranks = ranks.stream().mapToInt(Integer::intValue).toArray();
        }

        public String name()
        {
            return machine.getName();
        }

        public int slots()
        {
            return machine.getSlots();
        }

        /** The ranks in increasing order; empty if no process runs here. */
        public int[] ranks()
        {
            return ranks.clone();
        }

        public int nprocs()
        {
            return ranks.length;
        }

        @Override
        public String toString()
        {
            return "Hostname: " + name() + "\tNum Slots: " + slots() + "\n\tNum Procs: " + nprocs() + "\n\tRanks: " + Arrays.toString(ranks);
        }
    }

    private final List<Node> nodes;
    private final List<String> hosts;

    /**
     * @param machines  the machines, in the order they were given to the strategy
     * @param ranks     for each machine, the ranks it runs
     * @param hosts     the machine of every rank, by rank
     */
    Allocation(List<FMPJMachine> machines, List<List<Integer>> ranks, List<String> hosts)
    {
        List<Node> nodes = new ArrayList<>();

        for(int i = 0; i < machines.size(); i++)
            nodes.add(new Node(machines.get(i), ranks.get(i)));

        this.nodes = Collections.unmodifiableList(nodes);
        this.hosts = List.copyOf(hosts);
    }

    /** Every machine given to the strategy, in the same order. */
    public List<Node> nodes()
    {
        return nodes;
    }

    /** The machines that run at least one rank. */
    public List<Node> usedNodes()
    {
        return nodes.stream().filter(node -> node.nprocs() > 0).collect(Collectors.toList());
    }

    /** The machine of every rank: the one of rank {@code i} is the element {@code i}. */
    public List<String> hosts()
    {
        return hosts;
    }

    public int nprocs()
    {
        return hosts.size();
    }
}
