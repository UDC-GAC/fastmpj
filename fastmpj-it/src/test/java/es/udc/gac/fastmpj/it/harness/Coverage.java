package es.udc.gac.fastmpj.it.harness;

import java.util.List;
import java.util.Optional;

/**
 * Code coverage of the ranks (profile {@code coverage}): the ranks are JVMs that {@code fmpjrun} starts, so the JaCoCo
 * agent that Maven prepares has to be given to {@code fmpjrun}, which passes the JVM arguments that it does not know
 * to every rank. The commands of the runtime ({@code fmpjrun}, the daemons...) are measured too: their JVM options are
 * those of {@code fmpjDaemonJvmOpts}, so the agent goes there.
 */
public final class Coverage
{
    private Coverage()
    {}

    /** Arguments to add to the command of a job so that its ranks are measured: none unless the profile is active. */
    public static List<String> jvmArguments()
    {
        return jvmArguments(System.getProperty("fastmpj.it.agent"));
    }

    public static List<String> jvmArguments(String agent)
    {
        if(agent == null || agent.isBlank() || agent.startsWith("${"))
            return List.of();

        return List.of(agent.strip());
    }

    /** The value of {@code fmpjDaemonJvmOpts} for a copy of the distribution that is measured: the defaults of the runtime and the agent. */
    public static Optional<String> daemonJvmOptions(String agent)
    {
        return jvmArguments(agent).stream().findFirst().map(a -> "-Xms64M -Xmx512M " + a);
    }
}
