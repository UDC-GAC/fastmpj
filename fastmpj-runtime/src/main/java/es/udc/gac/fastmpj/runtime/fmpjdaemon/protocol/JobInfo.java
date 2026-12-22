package es.udc.gac.fastmpj.runtime.fmpjdaemon.protocol;

import java.util.Objects;

/** A job that a daemon is running, as {@code fmpjdtrace} lists it. */
public final class JobInfo
{
    /** Bytes of a job in the list before its client: id, ranks, start and the length of the client. */
    static final int FIXED_SIZE = 8 + 4 + 4 + 8 + 2;

    private final long id;
    private final int firstRank;
    private final int lastRank;
    private final long startedMillis;
    private final String client;

    public JobInfo(long id, int firstRank, int lastRank, long startedMillis, String client)
    {
        this.id = id;
        this.firstRank = firstRank;
        this.lastRank = lastRank;
        this.startedMillis = startedMillis;
        this.client = client;
    }

    public long id()
    {
        return id;
    }

    public int firstRank()
    {
        return firstRank;
    }

    public int lastRank()
    {
        return lastRank;
    }

    /** Milliseconds since 1970 at which the daemon accepted the job. */
    public long startedMillis()
    {
        return startedMillis;
    }

    /** The address of the client. */
    public String client()
    {
        return client;
    }

    @Override
    public boolean equals(Object other)
    {
        if(!(other instanceof JobInfo))
            return false;

        JobInfo that = (JobInfo) other;
        return id == that.id && firstRank == that.firstRank && lastRank == that.lastRank && startedMillis == that.startedMillis
                && client.equals(that.client);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(id, firstRank, lastRank, startedMillis, client);
    }

    @Override
    public String toString()
    {
        return "job " + id + ": ranks " + firstRank + "-" + lastRank + ", started " + startedMillis + ", client " + client;
    }
}
