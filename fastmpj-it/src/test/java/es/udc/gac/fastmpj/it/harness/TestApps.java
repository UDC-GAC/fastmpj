package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/** The applications that the tests run (module sources in {@code src/main/java}). */
public final class TestApps
{
    private static final String PACKAGE = "es.udc.gac.fastmpj.it.apps";

    /** Application with a behavior per first argument, see its documentation. */
    public static final String PROBE = PACKAGE + ".Probe";

    /** Application that prints its arguments, properties and environment variables, see its documentation. */
    public static final String ECHO = PACKAGE + ".Echo";

    /** Application that calls the operations of the device layer with invalid arguments, see its documentation. */
    public static final String DEVICE_ARGS = PACKAGE + ".DeviceArgs";

    /** Application with a behavior per first argument that checks the harness of the MPI programs, see its documentation. */
    public static final String CHECK_SAMPLE = PACKAGE + ".CheckSample";

    /** Application that prints the values that the ranks read from collectives.properties, see its documentation. */
    public static final String CONFIG_VALUE = PACKAGE + ".ConfigValue";

    /** Application that is run from a jar and uses another jar, see its documentation. */
    public static final String JAR_APP = PACKAGE + ".JarApp";

    private TestApps()
    {}

    /** Directory with the compiled classes of the applications, to pass with {@code -cp}. */
    public static Path classes()
    {
        String dir = System.getProperty("fastmpj.it.apps");

        if(dir == null || !Files.isDirectory(Path.of(dir)))
            throw new IllegalStateException("The applications were not found (fastmpj.it.apps=" + dir + ")");

        return Path.of(dir);
    }

    /**
     * Creates {@code dir/app/app.jar}, with {@link #JAR_APP} as main class and a manifest whose
     * {@code Class-Path} names {@code ../deps/dep.jar}, which holds the class it needs. A runtime
     * that does not resolve that relative to the jar does not find it.
     */
    public static Path createJarWithDependency(Path dir)
    {
        try
        {
            Path deps = Files.createDirectories(dir.resolve("deps"));
            Path app = Files.createDirectories(dir.resolve("app"));

            try(JarOutputStream out = new JarOutputStream(Files.newOutputStream(deps.resolve("dep.jar"))))
            {
                add(out, PACKAGE + ".Dep");
            }

            Manifest manifest = new Manifest();
            manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, JAR_APP);
            manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, "../deps/dep.jar");

            Path jar = app.resolve("app.jar");

            try(JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest))
            {
                add(out, JAR_APP);
            }

            return jar;
        }
        catch(IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    private static void add(JarOutputStream out, String className) throws IOException
    {
        String entry = className.replace('.', '/') + ".class";
        out.putNextEntry(new JarEntry(entry));
        out.write(Files.readAllBytes(classes().resolve(entry)));
        out.closeEntry();
    }
}
