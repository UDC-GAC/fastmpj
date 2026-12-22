package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.System.Logger.Level;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;
import es.udc.gac.fastmpj.runtime.FMPJConfigException;
import es.udc.gac.fastmpj.runtime.FMPJLogging;

/** The choice of the bootstrap method. Each call builds its launcher from the configuration and the environment that it is given, and keeps nothing. */
public final class Launchers
{
    private static final System.Logger LOG = FMPJLogging.getLogger(Launchers.class);

    private Launchers()
    {}

    /**
     * The launcher that fmpjBootstrap names, or the first one that is available if it says auto (or something that is no method).
     *
     * @param env the environment of the process
     * @throws FMPJConfigException the method that was asked for is not available; the message says why
     */
    public static Launcher select(FMPJConfig config, Map<String, String> env)
    {
        String value = config.bootstrap();
        Launcher asked = null;

        if(value.equalsIgnoreCase("ssh"))
            asked = new SSHLauncher(config, env);
        else if(value.equalsIgnoreCase("grid_engine") || value.equalsIgnoreCase("ge"))
            asked = new GridEngineLauncher(config, env);
        else if(value.equalsIgnoreCase("slurm"))
            asked = new SLURMLauncher(config, env);
        else if(value.equalsIgnoreCase("pbs") || value.equalsIgnoreCase("torque"))
            asked = new TMLauncher(config, env);
        else if(value.equalsIgnoreCase("wmi"))
            asked = new WMILauncher(config, env);
        else if(value.equalsIgnoreCase("manual"))
            asked = new ManualLauncher(config, env);

        Launcher launcher;

        if(asked == null)
            launcher = autoDetect(config, env);
        else if(asked.isAvailable())
            launcher = asked;
        else
            throw new FMPJConfigException("FastMPJ Runtime was unable to select <" + value + "> as an available bootstrap method in this system:\n\t- "
                    + asked.getNotAvailableReason());

        LOG.log(Level.INFO, () -> "Bootstrap method selected: method=" + launcher + ", requested=" + value);

        return launcher;
    }

    /** The first available, in the order of preference: the schedulers, then ssh, and manual, which is always available. */
    private static Launcher autoDetect(FMPJConfig config, Map<String, String> env)
    {
        Launcher[] candidates = {new GridEngineLauncher(config, env), new TMLauncher(config, env), new SLURMLauncher(config, env),
                new WMILauncher(config, env), new SSHLauncher(config, env)};

        for(Launcher candidate : candidates)
            if(candidate.isAvailable())
                return candidate;

        return new ManualLauncher(config, env);
    }
}
