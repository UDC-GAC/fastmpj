package es.udc.gac.fastmpj.runtime.launcher;

import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.FMPJConfig;

final class ManualLauncher extends Launcher
{
    ManualLauncher(FMPJConfig config, Map<String, String> env)
    {
        super(config, env);
    }

    @Override
    public Nodes discover(String machineFile, int defaultSlots)
    {
        return fromHostfile(machineFile, defaultSlots);
    }

    @Override
    public boolean startsDaemons()
    {
        return false;
    }

    @Override
    public List<String> getLaunchCommand(String machine, int port)
    {
        return null;
    }

    @Override
    public boolean failed(int daemon, String[] error)
    {
        return false;
    }

    @Override
    public String toString()
    {
        return "Manual";
    }

    @Override
    public boolean isAvailable()
    {
        /* This launcher is always available */
        return true;
    }
}
