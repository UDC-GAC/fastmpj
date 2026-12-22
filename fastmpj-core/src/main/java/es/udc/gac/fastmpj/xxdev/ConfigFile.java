package es.udc.gac.fastmpj.xxdev;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Loads a configuration file of the core (collectives.properties, niodev.properties...).
 * <p>
 * The file that is packaged next to the class that uses it holds the default values. A file with
 * the same name in the {@code conf} directory of the installation overrides the keys that it
 * defines. The installation is the {@code fmpj.home} system property or, if it is not set, the
 * {@code FMPJ_HOME} environment variable; without either, the defaults are all there is. A missing
 * file in {@code conf} is not an error, since FastMPJ must work without it.
 */
public final class ConfigFile
{
    private ConfigFile()
    {
    }

    /**
     * @param owner the class that uses the file: the defaults are the resource {@code name} of its package
     * @param name  file name, for example "niodev.properties"
     * @throws XxDevException if the defaults are not in the jar or the file of the installation cannot be read
     */
    public static Map<String, String> load(Class<?> owner, String name)
    {
        String home = System.getProperty("fmpj.home");

        if(home == null || home.isBlank())
            home = System.getenv("FMPJ_HOME");

        return load(owner, name, home);
    }

    /**
     * Where the file of the installation that overrides {@code name} is (or would be), or null if there is no installation.
     * The file may not exist.
     */
    public static Path installedFile(String name)
    {
        String home = System.getProperty("fmpj.home");

        if(home == null || home.isBlank())
            home = System.getenv("FMPJ_HOME");

        return home == null || home.isBlank() ? null : Path.of(home, "conf", name);
    }

    static Map<String, String> load(Class<?> owner, String name, String fmpjHome)
    {
        Properties merged = new Properties();

        try(InputStream defaults = owner.getResourceAsStream(name))
        {
            if(defaults == null)
                throw new XxDevException("The default configuration " + name + " is missing from the FastMPJ jar of " + owner.getName());

            merged.load(defaults);
        }
        catch(IOException e)
        {
            throw new XxDevException("Cannot read the default configuration " + name + ": " + e, e);
        }

        if(fmpjHome != null && !fmpjHome.isBlank())
        {
            Path file = Path.of(fmpjHome, "conf", name);

            if(Files.isRegularFile(file))
            {
                try(InputStream in = Files.newInputStream(file))
                {
                    merged.load(in);
                }
                catch(IOException | IllegalArgumentException e)
                {
                    // IllegalArgumentException: Properties.load rejects a malformed Unicode escape
                    throw new XxDevException("Cannot read the configuration file " + file + ": " + e.getMessage(), e);
                }
            }
        }

        Map<String, String> values = new HashMap<>();

        for(String key : merged.stringPropertyNames())
            values.put(key, merged.getProperty(key));

        return values;
    }
}
