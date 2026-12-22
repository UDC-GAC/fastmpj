package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.util.Arrays;
import java.util.List;

import es.udc.gac.fastmpj.runtime.JobSpec;

/** What a {@code StartJob} frame asks a daemon to do. */
public final class StartJob
{
    private final JobSpec spec;
    private final int[] ranks;
    private final List<String> hosts;

    /**
     * @param ranks the ranks that the daemon starts
     * @param hosts the machine of every rank of the job, by rank
     */
    public StartJob(JobSpec spec, int[] ranks, List<String> hosts)
    {
        this.spec = spec;
        this.ranks = ranks.clone();
        this.hosts = List.copyOf(hosts);
    }

    public JobSpec spec()
    {
        return spec;
    }

    public int[] ranks()
    {
        return ranks.clone();
    }

    public List<String> hosts()
    {
        return hosts;
    }

    /** The values of the environment of the job are not in it: they may be secrets. */
    @Override
    public String toString()
    {
        return "StartJob[" + spec + ", ranks=" + Arrays.toString(ranks) + ", hosts=" + hosts + "]";
    }
}
