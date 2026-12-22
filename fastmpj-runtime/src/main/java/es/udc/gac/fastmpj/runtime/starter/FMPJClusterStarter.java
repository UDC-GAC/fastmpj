package es.udc.gac.fastmpj.runtime.starter;

import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJLogging;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import es.udc.gac.fastmpj.runtime.JobSpec;


public class FMPJClusterStarter extends FMPJStarter
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJClusterStarter.class);

    public FMPJClusterStarter(JobSpec spec, int[] ranks, List<String> hosts, FMPJConfig config)
    {
        super(spec, ranks, hosts, config);
    }

    @Override
    public List<Process> run() throws FMPJRuntimeException
    {
        List<Process> processes = new ArrayList<>();
        String[] binding = null;
        String topologyFile = null;

        LOG.log(Level.INFO, () -> "Starting one JVM per rank: processes=" + ranks.length + ", ranks=" + Arrays.toString(ranks));

        /* Creating temporal local machine file */
        String hostfile = FMPJRuntimeUtil.createMachinesFile(hosts());

        if(bindingRequested())
        {
            /* Getting CPU binding for each rank */
            binding = FMPJStarter.getCPUBinding(spec.cpuBinding(), spec.displayBinding(), ranks.length, this::addNotice);

            /* Getting local HWLOC topology file */
            topologyFile = FMPJStarter.getTopologyFile();
        }

        for(int i=0; i<ranks.length; i++)
        {
            List<String> command = builder.command(ranks[i], hostfile, topologyFile, binding == null ? null : binding[i]);
            /* Launch new JVM */
            processes.add(FMPJStarter.launchJVM(command, spec.wdir(), builder.environment()));
        }
        return processes;
    }

    @Override
    public String toString()
    {
        return "CLUSTER";
    }
}
