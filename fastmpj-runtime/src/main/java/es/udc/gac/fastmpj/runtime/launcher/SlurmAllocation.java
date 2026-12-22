package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

/**
 * The machines of a SLURM allocation, from the text of its environment variables. It is apart from {@link SLURMLauncher} so that it can
 * be used without a FastMPJ installation, which the initialization of {@link Launcher} needs.
 */
final class SlurmAllocation
{
    private static final System.Logger LOG = FMPJLogging.getLogger(SlurmAllocation.class);
    private static final String IntegerPattern = "(\\d+)";
    private static final Pattern TasksPerNodePattern = Pattern.compile("(\\d+)(?:\\(x(\\d+)\\))?");

    private SlurmAllocation()
    {
    }

    /**
     * The machines of a SLURM allocation, from the values of its environment variables. A task count of -1 means that SLURM did not
     * set it, and it is not checked.
     */
    static List<FMPJMachine> parse(String nodelist, String tasksPerNode, int nnodes, int ntasks)
    {
        LOG.log(Level.DEBUG, () -> "Parsing the SLURM allocation: SLURM_JOB_NODELIST=" + nodelist + ", SLURM_TASKS_PER_NODE=" + tasksPerNode
                + ", SLURM_NNODES=" + nnodes + ", SLURM_NTASKS=" + ntasks);

        List<String> nodes = parseNodeList(nodelist);
        List<Integer> tasksOfNode = parseTasksPerNode(tasksPerNode);

        /*
         * SLURM can return more task entries than nodes: srun -N 30 -w odin001 gives one node and 4(x30). Which of the thirty nodes
         * the tasks belong to is unknown, so such an allocation is an error.
         */
        if(tasksOfNode.size() != nnodes)
            throw new FMPJRuntimeException("$SLURM_NNODES <"+nnodes+"> is not equals to the number of nodes parsed <"+tasksOfNode.size()+"> from $SLURM_TASKS_PER_NODE <"+tasksPerNode+">");

        if(nodes.size() != nnodes)
            throw new FMPJRuntimeException("$SLURM_NNODES <"+nnodes+"> is not equals to the number of nodes parsed <"+nodes.size()+"> from $SLURM_NODELIST <"+nodelist+">");

        List<FMPJMachine> machines = new ArrayList<>();
        int total = 0;

        for(int i=0;i<nodes.size();i++)
        {
            machines.add(new FMPJMachine(nodes.get(i),tasksOfNode.get(i)));
            total += tasksOfNode.get(i);
        }

        if(ntasks != -1 && total != ntasks)
            throw new FMPJRuntimeException("$SLURM_NTASKS <"+ntasks+"> is not equals to the number of tasks parsed <"+total+"> from $SLURM_TASKS_PER_NODE <"+tasksPerNode+">");

        LOG.log(Level.DEBUG, () -> "SLURM allocation parsed: nodes=" + machines.size() + ", machines=" + describe(machines));

        return machines;
    }

    private static String describe(List<FMPJMachine> machines)
    {
        List<String> described = new ArrayList<>();

        for(FMPJMachine machine: machines)
            described.add(machine.getName()+":"+machine.getSlots());

        return described.toString();
    }

    /**
     * Expands the SLURM host list, for example foo[2-10,12,99-105],bar,foobar[3-11]: comma separated names whose bracket groups hold
     * numbers and ranges, with optional text before, between and after the groups. A range keeps the zeros of its first number.
     */
    static List<String> parseNodeList(String nodelist)
    {
        if(nodelist == null || nodelist.trim().isEmpty())
            throw new FMPJRuntimeException("No hosts were found in $SLURM_NODELIST <"+nodelist+">. Please check to ensure you have a SLURM allocation.");

        String list = nodelist.trim();
        List<String> hosts = new ArrayList<>();
        boolean inBrackets = false;
        int start = 0;

        /* The commas inside the brackets separate numbers, the others separate names */
        for(int i=0;i<=list.length();i++)
        {
            char c = i < list.length() ? list.charAt(i) : ',';

            if(c == '[')
            {
                if(inBrackets)
                    throw nodeListError(list, "nested brackets");

                inBrackets = true;
            }
            else if(c == ']')
            {
                if(!inBrackets)
                    throw nodeListError(list, "unbalanced brackets");

                inBrackets = false;
            }
            else if(c == ',' && !inBrackets)
            {
                expandNames("", list.substring(start, i), list, hosts);
                start = i+1;
            }
        }

        if(inBrackets)
            throw nodeListError(list, "unbalanced brackets");

        return hosts;
    }

    private static void expandNames(String prefix, String rest, String list, List<String> hosts)
    {
        int open = rest.indexOf('[');

        if(open < 0)
        {
            if(prefix.isEmpty() && rest.isEmpty())
                throw nodeListError(list, "empty host name");

            hosts.add(prefix+rest);
            return;
        }

        /* The brackets are balanced and not nested, checked by the caller */
        int close = rest.indexOf(']', open);
        String head = prefix+rest.substring(0, open);

        if(head.isEmpty())
            throw nodeListError(list, "bracket group without a host name");

        for(String number: expandNumbers(rest.substring(open+1, close), list))
            expandNames(head+number, rest.substring(close+1), list, hosts);
    }

    private static List<String> expandNumbers(String group, String list)
    {
        List<String> numbers = new ArrayList<>();

        for(String part: group.split(",", -1))
        {
            int dash = part.indexOf('-');
            String first = dash < 0 ? part : part.substring(0, dash);
            String last = dash < 0 ? part : part.substring(dash+1);

            if(!first.matches(IntegerPattern) || !last.matches(IntegerPattern))
                throw nodeListError(list, "invalid number or range <"+part+">");

            if(dash < 0)
            {
                numbers.add(part);
                continue;
            }

            long from;
            long to;

            try
            {
                from = Integer.parseInt(first);
                to = Integer.parseInt(last);
            }
            catch(NumberFormatException e)
            {
                throw nodeListError(list, "range <"+part+"> is out of bounds");
            }

            if(from > to)
                throw nodeListError(list, "range <"+part+"> is reversed");

            for(long n=from;n<=to;n++)
                numbers.add(String.format(Locale.ROOT, "%0"+first.length()+"d", n));
        }

        return numbers;
    }

    private static FMPJRuntimeException nodeListError(String list, String reason)
    {
        return new FMPJRuntimeException("Error parsing $SLURM_NODELIST <"+list+">: "+reason);
    }

    /**
     * Expands SLURM_TASKS_PER_NODE, for example 2(x10),5,100(x16): the tasks of each node, where (xN) repeats a count for N
     * consecutive nodes.
     */
    static List<Integer> parseTasksPerNode(String tasksPerNode)
    {
        if(tasksPerNode == null || tasksPerNode.trim().isEmpty())
            throw new FMPJRuntimeException("Error parsing $SLURM_TASKS_PER_NODE <"+tasksPerNode+">");

        List<Integer> tasks = new ArrayList<>();

        for(String token: tasksPerNode.trim().split(",", -1))
        {
            Matcher matcher = TasksPerNodePattern.matcher(token);
            int slots;
            int count;

            if(!matcher.matches())
                throw invalidTasks(token, tasksPerNode);

            try
            {
                slots = Integer.parseInt(matcher.group(1));
                count = matcher.group(2) == null ? 1 : Integer.parseInt(matcher.group(2));
            }
            catch(NumberFormatException e)
            {
                throw invalidTasks(token, tasksPerNode);
            }

            if(slots <= 0 || count <= 0)
                throw invalidTasks(token, tasksPerNode);

            for(int j=0;j<count;j++)
                tasks.add(slots);
        }

        return tasks;
    }

    private static FMPJRuntimeException invalidTasks(String token, String tasksPerNode)
    {
        return new FMPJRuntimeException("Error parsing slots from invalid token <"+token+"> in $SLURM_TASKS_PER_NODE <"+tasksPerNode+">");
    }
}
