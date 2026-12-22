package es.udc.gac.fastmpj.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import es.udc.gac.fastmpj.runtime.allocation.Allocation;
import es.udc.gac.fastmpj.runtime.allocation.FMPJAllocationFillupStrategy;
import es.udc.gac.fastmpj.runtime.allocation.FMPJMachine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FMPJRuntimeUtilTest
{
    private static final String SEPARATOR = "#------------------------------------------------------------";

    @TempDir
    Path dir;

    private static String printed(Runnable action)
    {
        PrintStream original = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));

        try
        {
            action.run();
        }
        finally
        {
            System.setOut(original);
        }

        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    private Path jarWithManifest(String name, String mainClass) throws IOException
    {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");

        if(mainClass != null)
            manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);

        Path jar = dir.resolve(name);

        try(JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest))
        {
            out.putNextEntry(new JarEntry("a.txt"));
            out.write('a');
            out.closeEntry();
        }

        return jar;
    }

    @Test
    void theJobMapListsTheMachinesThatRunProcesses()
    {
        Allocation allocation = new FMPJAllocationFillupStrategy().allocate(3, List.of(new FMPJMachine("a", 2), new FMPJMachine("b", 2), new FMPJMachine("c", 2)));

        String out = printed(() -> FMPJRuntimeUtil.printJobMap(allocation));

        assertEquals(SEPARATOR + "\n#                       JOB MAP\n" + SEPARATOR + "\n"
                + "# Hostname: a\tNum Slots: 2\n\tNum Procs: 2\n\tRanks: [0, 1]\n"
                + "# Hostname: b\tNum Slots: 2\n\tNum Procs: 1\n\tRanks: [2]\n"
                + SEPARATOR + "\n", out.replace("\r\n", "\n"));
    }

    @Test
    void theManifestOfAJarIsRead() throws IOException
    {
        Manifest manifest = FMPJRuntimeUtil.getManifestFromJarFile(jarWithManifest("app.jar", "my.Main").toString());

        assertEquals("my.Main", manifest.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS));
    }

    @Test
    void aMissingJarIsReportedWithItsPath()
    {
        String jar = dir.resolve("missing.jar").toString();

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, () -> FMPJRuntimeUtil.getManifestFromJarFile(jar));

        assertTrue(e.getMessage().contains("can not find the jar file <" + jar + ">"), e.getMessage());
    }

    @Test
    void aJarWithoutManifestIsReported() throws IOException
    {
        Path jar = dir.resolve("plain.zip");

        try(ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar)))
        {
            out.putNextEntry(new ZipEntry("a.txt"));
            out.write('a');
            out.closeEntry();
        }

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, () -> FMPJRuntimeUtil.getManifestFromJarFile(jar.toString()));

        assertTrue(e.getMessage().contains("can not find the manifest in the jar file <" + jar + ">"), e.getMessage());
    }

    @Test
    void aFileThatIsNotAJarIsReported() throws IOException
    {
        Path file = dir.resolve("text.jar");

        Files.writeString(file, "not a jar");

        assertThrows(FMPJRuntimeException.class, () -> FMPJRuntimeUtil.getManifestFromJarFile(file.toString()));
    }

    @Test
    void theApplicationOfAJarIsItsMainClass() throws IOException
    {
        Manifest manifest = FMPJRuntimeUtil.getManifestFromJarFile(jarWithManifest("app.jar", "my.Main").toString());

        assertEquals("my.Main", FMPJRuntimeUtil.getAppNameFromManifestFile(manifest));
    }

    @Test
    void aJarWithoutMainClassIsReported() throws IOException
    {
        Manifest manifest = FMPJRuntimeUtil.getManifestFromJarFile(jarWithManifest("nomain.jar", null).toString());

        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, () -> FMPJRuntimeUtil.getAppNameFromManifestFile(manifest));

        assertTrue(e.getMessage().contains("MAIN_CLASS"), e.getMessage());
    }

    @Test
    void theBindingPoliciesHaveNames()
    {
        assertEquals("none", FMPJRuntimeUtil.CPUBindingToString(FMPJRuntimeUtil.CPU_BINDING_NONE));
        assertEquals("core", FMPJRuntimeUtil.CPUBindingToString(FMPJRuntimeUtil.CPU_BINDING_CORE));
    }

    @Test
    void anUnknownBindingPolicyIsAnError()
    {
        FMPJRuntimeException e = assertThrows(FMPJRuntimeException.class, () -> FMPJRuntimeUtil.CPUBindingToString(99));

        assertTrue(e.getMessage().contains("<99>"), e.getMessage());
    }

    @Test
    void theBindingNamesAreNotCaseSensitive()
    {
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_NONE, FMPJRuntimeUtil.CPUBindingToInt("none"));
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_NONE, FMPJRuntimeUtil.CPUBindingToInt("NONE"));
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_CORE, FMPJRuntimeUtil.CPUBindingToInt("core"));
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_CORE, FMPJRuntimeUtil.CPUBindingToInt("Core"));
    }

    @Test
    void anUnknownBindingNameMeansNone()
    {
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_NONE, FMPJRuntimeUtil.CPUBindingToInt("socket"));
    }

    @Test
    void theMachinesFileHasOneMachinePerLine() throws IOException
    {
        String path = FMPJRuntimeUtil.createMachinesFile(List.of("a", "b:2", "c"));

        assertEquals(List.of("a", "b:2", "c"), Files.readAllLines(Path.of(path)));
    }

    @Test
    void withoutMachinesThereIsAPlaceholderName()
    {
        assertEquals("hostfile_mock", FMPJRuntimeUtil.createMachinesFile(null));
    }
}
