package es.udc.gac.fastmpj.it;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The runtime puts lib/&lt;device&gt;.jar on the class path of a rank and Device.newInstance finds the device through the
 * provider that the jar declares, so each jar of a device must declare exactly its own, and the jars of the base
 * (xxdev.jar) must not name any device.
 */
class DeviceJarsIT
{
    private static final String PROVIDER_TYPE = "es.udc.gac.fastmpj.xxdev.DeviceProvider";
    private static final String PROVIDERS = "META-INF/services/" + PROVIDER_TYPE;
    private static final String BASE = "es/udc/gac/fastmpj/xxdev/";

    @TempDir
    Path tmp;

    private Path lib;

    @BeforeEach
    void extract()
    {
        lib = FastMpjHome.extract(tmp).path().resolve("lib");
    }

    private Set<String> entries(String jar) throws Exception
    {
        try(JarFile file = new JarFile(lib.resolve(jar).toFile()))
        {
            return file.stream().map(e -> e.getName()).collect(Collectors.toCollection(TreeSet::new));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"niodev", "ibvdev", "mxdev", "mxmdev", "psmdev", "ugnidev", "mpidev", "smdev"})
    void eachDeviceJarDeclaresItsOwnProvider(String device) throws Exception
    {
        String jar = device.equals("smdev") ? "smdev-unshared.jar" : device + ".jar";

        assertTrue(entries(jar).contains(PROVIDERS), jar + " declares no provider");

        // The class loader of a rank: the base and the jar of the device from lib/, with nothing of this build above them
        URL[] urls = {lib.resolve("xxdev.jar").toUri().toURL(), lib.resolve(jar).toUri().toURL()};

        try(URLClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader()))
        {
            Class<?> type = Class.forName(PROVIDER_TYPE, true, loader);
            List<String> names = new ArrayList<>();

            for(Object provider : ServiceLoader.load(type, loader))
                names.add((String) type.getMethod("name").invoke(provider));

            assertEquals(List.of(device), names, jar);
        }
    }

    @Test
    void theBaseJarNamesNoDevice() throws Exception
    {
        for(String entry : entries("xxdev.jar"))
        {
            assertFalse(entry.startsWith(BASE) && entry.substring(BASE.length()).contains("/"), "a device class in xxdev.jar: " + entry);
            assertFalse(entry.startsWith("META-INF/services/"), "a service declared by xxdev.jar: " + entry);
        }

        assertTrue(entries("xxdev.jar").contains(BASE + "DeviceProvider.class"));
    }

    @Test
    void theSharedJarOfSmdevHasTheSharedClassesAndTheBaseOnesTheyUse() throws Exception
    {
        Set<String> shared = entries("smdev-shared.jar");

        for(String base : List.of("ProcessID", "Request", "Status", "SpinWait", "XxDevException", "XxDevTruncateException"))
            assertTrue(shared.contains(BASE + base + ".class"), base + " is not in smdev-shared.jar");

        assertTrue(shared.contains(BASE + "smdev/SMQueueManager.class"));
        assertFalse(shared.stream().anyMatch(e -> e.startsWith(BASE + "smdev/unshared/")), "the unshared device is in smdev-shared.jar");
        assertFalse(shared.contains(PROVIDERS), "smdev-shared.jar must not declare the provider: it is loaded by the system class loader");
    }
}
