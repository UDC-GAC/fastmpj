package es.udc.gac.fastmpj.runtime;

import java.lang.System.Logger.Level;
import java.util.List;

import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Result;
import es.udc.gac.fastmpj.runtime.ProcessSupervisor.Watched;

/* Utility class for handling IO */

class FMPJIOUtil
{
    private static final System.Logger LOG = FMPJLogging.getLogger(FMPJIOUtil.class);

    private FMPJIOUtil(){}

    /**
     * Used in JobRunner to get the output of the processes launched in localhost.
     *
     * @return the exit code of the job: that of the first process that failed, 0 if none did
     */
    static int getLocalHostOutput(List<Watched> processes, String host, boolean tagOutput)
    {
        LOG.log(Level.DEBUG, () -> "Relaying the output of the local processes to the console: processes=" + processes.size());

        Result result = ProcessSupervisor.supervise(processes, (line, rank) -> FMPJIOUtil.printLine(line, rank, tagOutput));

        LOG.log(Level.DEBUG, "Output relay of the local processes finished");

        if(result.failure() == null)
            return 0;

        System.err.println(ProcessSupervisor.abortMessage(result.failure(), host, result.killed()));
        return result.failure().code();
    }

    private static void printLine(String line, int rank, boolean tagOutput)
    {
        if(tagOutput == false)
            System.out.println(line);
        else
            System.out.println("["+rank+"]"+line);
    }
}
