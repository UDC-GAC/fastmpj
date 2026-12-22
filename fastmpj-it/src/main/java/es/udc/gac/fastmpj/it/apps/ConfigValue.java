package es.udc.gac.fastmpj.it.apps;

import java.util.Map;

import es.udc.gac.fastmpj.xxdev.ConfigFile;
import mpi.Intracomm;

/**
 * Prints {@code key=value} for each argument, with the value that the ranks read from {@code collectives.properties} (the
 * defaults of the jar and, over them, those of {@code $FMPJ_HOME/conf}), or {@code key=<none>}. It does not use MPI.
 */
public class ConfigValue
{
    public static void main(String[] args)
    {
        Map<String, String> properties = ConfigFile.load(Intracomm.class, "collectives.properties");

        for(String key : args)
            System.out.println(key + "=" + properties.getOrDefault(key, "<none>"));
    }
}
