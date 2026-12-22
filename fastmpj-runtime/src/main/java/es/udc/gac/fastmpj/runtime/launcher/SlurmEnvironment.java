package es.udc.gac.fastmpj.runtime.launcher;

import java.util.Map;

/**
 * The variables that SLURM sets in a job, checked. It is apart from {@link SLURMLauncher} so that it can be used without a
 * FastMPJ installation, which the initialization of {@link Launcher} needs.
 */
final class SlurmEnvironment
{
    final String jobId;
    final String nodeList;
    final String tasksPerNode;
    final int nnodes;
    /** -1 if SLURM did not set it (the job did not ask for a number of tasks). */
    final int ntasks;
    final String cpusPerTask;

    private SlurmEnvironment(String jobId, String nodeList, String tasksPerNode, int nnodes, int ntasks, String cpusPerTask)
    {
        this.jobId = jobId;
        this.nodeList = nodeList;
        this.tasksPerNode = tasksPerNode;
        this.nnodes = nnodes;
        this.ntasks = ntasks;
        this.cpusPerTask = cpusPerTask;
    }

    /** The variables of a job. The message of the exception says what is wrong, as it is shown when SLURM was selected. */
    static SlurmEnvironment read(Map<String, String> env)
    {
        String jobId = first(env, "SLURM_JOBID", "SLURM_JOB_ID");
        String nodeList = first(env, "SLURM_NODELIST", "SLURM_JOB_NODELIST");
        String nnodes = first(env, "SLURM_NNODES", "SLURM_JOB_NUM_NODES");
        String ntasks = first(env, "SLURM_NTASKS", "SLURM_NPROCS");
        String tasksPerNode = env.get("SLURM_TASKS_PER_NODE");
        String cpusPerTask = env.get("SLURM_CPUS_PER_TASK");

        if(jobId == null)
            throw new IllegalArgumentException("SLURM was selected but the $SLURM_JOBID/$SLURM_JOB_ID environment variable is not set. Are you running your job under the SLURM job scheduler?");

        if(nodeList == null)
            throw new IllegalArgumentException("SLURM was selected but the $SLURM_NODELIST/$SLURM_JOB_NODELIST environment variable is not set. This is a fatal error");

        if(nnodes == null)
            throw new IllegalArgumentException("SLURM was selected but the $SLURM_NNODES/$SLURM_JOB_NUM_NODES environment variable is not set. This is a fatal error");

        if(tasksPerNode == null)
            throw new IllegalArgumentException("SLURM was selected but the $SLURM_TASKS_PER_NODE environment variable is not set. This is a fatal error");

        return new SlurmEnvironment(jobId, nodeList, tasksPerNode, number("SLURM_NNODES", nnodes), ntasks == null ? -1 : number("SLURM_NTASKS", ntasks),
                cpusPerTask == null ? "1" : cpusPerTask);
    }

    private static String first(Map<String, String> env, String name, String alternative)
    {
        String value = env.get(name);

        return value != null ? value : env.get(alternative);
    }

    private static int number(String name, String value)
    {
        try
        {
            return Integer.parseInt(value.trim());
        }
        catch(NumberFormatException e)
        {
            throw new IllegalArgumentException("SLURM was selected but the $"+name+" environment variable is not a number: '"+value+"'. This is a fatal error");
        }
    }
}
