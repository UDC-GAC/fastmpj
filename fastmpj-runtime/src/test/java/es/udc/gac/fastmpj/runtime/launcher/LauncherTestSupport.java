package es.udc.gac.fastmpj.runtime.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;

/** What the tests of the launchers need to build one without an installation of FastMPJ: a directory that looks like one, and its configuration. */
final class LauncherTestSupport
{
    private LauncherTestSupport()
    {}

    /** The configuration of a directory that has lib, with the bootstrap method that is given (null leaves the default, auto). */
    static FMPJConfig config(Path dir, String bootstrap) throws IOException
    {
        Path home = dir.resolve("home");
        Files.createDirectories(home.resolve("lib"));
        Files.createDirectories(home.resolve("conf"));

        if(bootstrap != null)
            Files.writeString(home.resolve("conf").resolve("runtime.properties"), "fmpjBootstrap=" + bootstrap + "\n");

        return FMPJConfig.load(null, Map.of("FMPJ_HOME", home.toString()), null);
    }

    static Map<String, String> slurm(String nodelist, String tasksPerNode, String nnodes, String ntasks)
    {
        Map<String, String> env = new HashMap<>();

        env.put("SLURM_JOB_ID", "42");
        env.put("SLURM_JOB_NODELIST", nodelist);
        env.put("SLURM_TASKS_PER_NODE", tasksPerNode);
        env.put("SLURM_NNODES", nnodes);

        if(ntasks != null)
            env.put("SLURM_NTASKS", ntasks);

        return env;
    }

    static Map<String, String> gridEngine(Path peHostfile, int nhosts, int nslots)
    {
        Map<String, String> env = new HashMap<>();

        env.put("SGE_ROOT", "/opt/sge");
        env.put("SGE_ARCH", "lx-amd64");
        env.put("JOB_ID", "9");
        env.put("PE_HOSTFILE", peHostfile.toString());
        env.put("NSLOTS", String.valueOf(nslots));
        env.put("NHOSTS", String.valueOf(nhosts));

        return env;
    }

    static Map<String, String> torque(Path nodefile)
    {
        Map<String, String> env = new HashMap<>();

        env.put("PBS_ENVIRONMENT", "PBS_BATCH");
        env.put("PBS_JOBID", "7.server");
        env.put("PBS_NODEFILE", nodefile.toString());

        return env;
    }

    static List<String> describe(List<FMPJMachine> machines)
    {
        return machines.stream().map(m -> m.getName() + ":" + m.getSlots()).collect(Collectors.toList());
    }
}
