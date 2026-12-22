package es.udc.gac.fastmpj.runtime.launcher;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlurmEnvironmentTest
{
    private static Map<String, String> job()
    {
        Map<String, String> env = new HashMap<String, String>();

        env.put("SLURM_JOB_ID", "42");
        env.put("SLURM_JOB_NODELIST", "n[1-2]");
        env.put("SLURM_TASKS_PER_NODE", "2(x2)");
        env.put("SLURM_NNODES", "2");
        env.put("SLURM_NTASKS", "4");

        return env;
    }

    private static String error(Map<String, String> env)
    {
        return assertThrows(IllegalArgumentException.class, () -> SlurmEnvironment.read(env)).getMessage();
    }

    @Test
    void readsTheVariablesOfAJob()
    {
        SlurmEnvironment slurm = SlurmEnvironment.read(job());

        assertEquals("42", slurm.jobId);
        assertEquals("n[1-2]", slurm.nodeList);
        assertEquals("2(x2)", slurm.tasksPerNode);
        assertEquals(2, slurm.nnodes);
        assertEquals(4, slurm.ntasks);
        assertEquals("1", slurm.cpusPerTask);
    }

    @Test
    void theOldNamesOfTheVariablesAreTheFirstChoice()
    {
        Map<String, String> env = job();

        env.put("SLURM_JOBID", "7");
        env.put("SLURM_NODELIST", "old[1-3]");
        env.put("SLURM_NPROCS", "9");

        SlurmEnvironment slurm = SlurmEnvironment.read(env);

        assertEquals("7", slurm.jobId);
        assertEquals("old[1-3]", slurm.nodeList);
        assertEquals(4, slurm.ntasks);
    }

    @Test
    void theOldNamesAreEnoughOnTheirOwn()
    {
        Map<String, String> env = new HashMap<String, String>();

        env.put("SLURM_JOBID", "7");
        env.put("SLURM_NODELIST", "n1");
        env.put("SLURM_TASKS_PER_NODE", "1");
        env.put("SLURM_NNODES", "1");
        env.put("SLURM_NPROCS", "1");

        SlurmEnvironment slurm = SlurmEnvironment.read(env);

        assertEquals("7", slurm.jobId);
        assertEquals("n1", slurm.nodeList);
        assertEquals(1, slurm.ntasks);
    }

    @Test
    void theNumberOfNodesComesFromTheJobVariableWhenTheOtherIsMissing()
    {
        Map<String, String> env = job();

        env.remove("SLURM_NNODES");
        env.put("SLURM_JOB_NUM_NODES", "3");

        assertEquals(3, SlurmEnvironment.read(env).nnodes);
    }

    @Test
    void theOldNameOfTheNumberOfNodesIsTheFirstChoice()
    {
        Map<String, String> env = job();

        env.put("SLURM_JOB_NUM_NODES", "5");

        assertEquals(2, SlurmEnvironment.read(env).nnodes);
    }

    @Test
    void theTaskCountIsMinusOneWhenTheJobDidNotAskForOne()
    {
        Map<String, String> env = job();

        env.remove("SLURM_NTASKS");

        assertEquals(-1, SlurmEnvironment.read(env).ntasks);
    }

    @Test
    void theValuesOfTheNumbersAreTrimmed()
    {
        Map<String, String> env = job();

        env.put("SLURM_NNODES", " 2 ");
        env.put("SLURM_NTASKS", "4\n");

        SlurmEnvironment slurm = SlurmEnvironment.read(env);

        assertEquals(2, slurm.nnodes);
        assertEquals(4, slurm.ntasks);
    }

    @Test
    void theCpusPerTaskAreTheOnesOfTheJob()
    {
        Map<String, String> env = job();

        env.put("SLURM_CPUS_PER_TASK", "8");

        assertEquals("8", SlurmEnvironment.read(env).cpusPerTask);
    }

    @Test
    void outsideSlurmTheJobIdIsMissing()
    {
        Map<String, String> env = job();

        env.remove("SLURM_JOB_ID");

        String message = error(env);

        assertTrue(message.contains("$SLURM_JOBID/$SLURM_JOB_ID"), message);
        assertTrue(message.contains("Are you running your job under the SLURM job scheduler?"), message);
    }

    @Test
    void theNodeListIsRequired()
    {
        Map<String, String> env = job();

        env.remove("SLURM_JOB_NODELIST");

        assertTrue(error(env).contains("$SLURM_NODELIST/$SLURM_JOB_NODELIST"));
    }

    @Test
    void theNumberOfNodesIsRequiredAndTheMessageNamesIt()
    {
        Map<String, String> env = job();

        env.remove("SLURM_NNODES");

        String message = error(env);

        assertTrue(message.contains("$SLURM_NNODES/$SLURM_JOB_NUM_NODES"), message);
        assertTrue(!message.contains("NODELIST"), message);
    }

    @Test
    void theTasksPerNodeAreRequired()
    {
        Map<String, String> env = job();

        env.remove("SLURM_TASKS_PER_NODE");

        assertTrue(error(env).contains("$SLURM_TASKS_PER_NODE"));
    }

    @Test
    void aNumberThatIsNotANumberNamesTheVariable()
    {
        Map<String, String> env = job();

        env.put("SLURM_NNODES", "two");

        String message = error(env);

        assertTrue(message.contains("SLURM_NNODES"), message);
        assertTrue(message.contains("two"), message);
    }

    @Test
    void aTaskCountThatIsNotANumberNamesTheVariable()
    {
        Map<String, String> env = job();

        env.put("SLURM_NTASKS", "many");

        String message = error(env);

        assertTrue(message.contains("SLURM_NTASKS"), message);
        assertTrue(message.contains("many"), message);
    }
}
