package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The jars that can go on the module path of an application carry a fixed {@code Automatic-Module-Name}, so the name does
 * not depend on the file name. The classifier jars of fastmpj-core are subsets of its main jar, which would be split packages
 * on the module path, and the runtime puts them on the class path, so they carry none.
 */
class ModuleNamesIT
{
    private static final String CORE = "es.udc.gac.fastmpj.core";
    private static final String RUNTIME = "es.udc.gac.fastmpj.runtime";
    private static final String EXAMPLES = "es.udc.gac.fastmpj.examples";

    @TempDir
    Path tmp;

    private Path lib;

    @BeforeEach
    void extract()
    {
        lib = FastMpjHome.extract(tmp).path().resolve("lib");
    }

    // The distribution has only the classifier jars of the core, so the main jar is the one that Maven gives to the test
    private static Path mainJarOfTheCore() throws URISyntaxException
    {
        Path location = Path.of(mpi.MPI.class.getProtectionDomain().getCodeSource().getLocation().toURI());

        assertTrue(Files.isRegularFile(location), "the core must be a packaged jar, not a classes directory: " + location);
        return location;
    }

    private static String moduleName(Path jar)
    {
        ModuleDescriptor descriptor = ModuleFinder.of(jar).findAll().iterator().next().descriptor();

        assertTrue(descriptor.isAutomatic(), jar + " has no module-info");
        return descriptor.name();
    }

    private static String declaredName(Path jar) throws IOException
    {
        try(JarFile file = new JarFile(jar.toFile()))
        {
            return file.getManifest().getMainAttributes().getValue("Automatic-Module-Name");
        }
    }

    @Test
    void theJarsOfTheModulePathHaveTheirModuleName() throws Exception
    {
        assertEquals(CORE, moduleName(mainJarOfTheCore()));
        assertEquals(RUNTIME, moduleName(lib.resolve("runtime.jar")));
        assertEquals(EXAMPLES, moduleName(lib.resolve("mpj-examples.jar")));
    }

    @Test
    void theThreeModulesResolveTogetherAndWithJhwloc() throws Exception
    {
        ModuleFinder finder = ModuleFinder.of(mainJarOfTheCore(), lib.resolve("runtime.jar"), lib.resolve("mpj-examples.jar"), lib.resolve("jhwloc.jar"));
        Set<String> roots = Set.of(CORE, RUNTIME, EXAMPLES);

        // A package in two of them (a split package) makes the resolution fail
        Configuration configuration = ModuleLayer.boot().configuration().resolve(finder, ModuleFinder.of(), roots);

        assertTrue(configuration.findModule(CORE).isPresent());
        assertTrue(configuration.findModule(RUNTIME).isPresent());
        assertTrue(configuration.findModule(EXAMPLES).isPresent());
    }

    @Test
    void theClassifierJarsOfTheCoreDeclareNoModuleName() throws Exception
    {
        List<Path> classifierJars;

        try(Stream<Path> jars = Files.list(lib))
        {
            classifierJars = jars.filter(p -> p.toString().endsWith(".jar"))
                    .filter(p -> !Set.of("runtime.jar", "mpj-examples.jar", "jhwloc.jar").contains(p.getFileName().toString()))
                    .sorted()
                    .collect(Collectors.toList());
        }

        assertTrue(classifierJars.size() >= 11, "the classifier jars of the core: " + classifierJars);

        for(Path jar: classifierJars)
            assertEquals(null, declaredName(jar), jar.getFileName().toString());
    }
}
