package es.udc.gac.fastmpj.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import es.udc.gac.fastmpj.runtime.starter.FMPJStarter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobSpecTest
{
    private static JobSpec.Builder app()
    {
        return JobSpec.builder().className("examples.HelloWorld");
    }

    @Test
    void theDefaultsAreThoseOfAJobWithoutOptions()
    {
        JobSpec spec = app().build();

        assertEquals(FMPJRuntimeUtil.DEFAULT_NP, spec.nprocs());
        assertEquals(FMPJRuntimeUtil.DEFAULT_DEVICE, spec.device());
        assertEquals(FMPJRuntimeUtil.DEFAULT_DEVICE_PORT, spec.devicePort());
        assertEquals(0, spec.psl(), "the device chooses the limit");
        assertEquals(System.getProperty("user.dir"), spec.wdir());
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_NONE, spec.cpuBinding());
        assertFalse(spec.displayBinding());
        assertFalse(spec.tagOutput());
        assertNull(spec.userClasspath());
        assertNull(spec.jarName());
        assertEquals("examples.HelloWorld", spec.className());
        assertTrue(spec.jvmArgs().isEmpty());
        assertTrue(spec.appArgs().isEmpty());
        assertTrue(spec.env().isEmpty());
    }

    @Test
    void everyValueGivenToTheBuilderIsInTheSpec()
    {
        JobSpec spec = JobSpec.builder().nprocs(8).device("smdev").devicePort(25000).psl(1000).wdir("/work").jarName("/a/app.jar")
                .className("my.Main").userClasspath("/x:/y").cpuBinding(FMPJRuntimeUtil.CPU_BINDING_CORE).displayBinding(true)
                .jvmArgs(List.of("-Xmx1g")).appArgs(List.of("a", "b")).env(Map.of("K", "v")).tagOutput(true).build();

        assertEquals(8, spec.nprocs());
        assertEquals("smdev", spec.device());
        assertEquals(25000, spec.devicePort());
        assertEquals(1000, spec.psl());
        assertEquals("/work", spec.wdir());
        assertEquals("/a/app.jar", spec.jarName());
        assertEquals("my.Main", spec.className());
        assertEquals("/x:/y", spec.userClasspath());
        assertEquals(FMPJRuntimeUtil.CPU_BINDING_CORE, spec.cpuBinding());
        assertTrue(spec.displayBinding());
        assertEquals(List.of("-Xmx1g"), spec.jvmArgs());
        assertEquals(List.of("a", "b"), spec.appArgs());
        assertEquals(Map.of("K", "v"), spec.env());
        assertTrue(spec.tagOutput());
    }

    @Test
    void smdevRunsTheRanksAsThreadsOfOneJvmAndTheOtherDevicesOneJvmEach()
    {
        assertEquals(FMPJStarter.MULTICORE, app().device("smdev").build().starter());
        assertEquals(FMPJStarter.MULTICORE, app().device("SmDev").build().starter());
        assertEquals(FMPJStarter.CLUSTER, app().device("niodev").build().starter());
        assertEquals(FMPJStarter.CLUSTER, app().device("ibvdev").build().starter());
    }

    @Test
    void changingWhatWasGivenToTheBuilderDoesNotChangeTheSpec()
    {
        List<String> jvmArgs = new ArrayList<>(List.of("-Xmx1g"));
        List<String> appArgs = new ArrayList<>(List.of("a"));
        Map<String, String> env = new HashMap<>(Map.of("K", "v"));

        JobSpec spec = app().jvmArgs(jvmArgs).appArgs(appArgs).env(env).build();

        jvmArgs.add("-Xms1g");
        appArgs.add("b");
        env.put("L", "w");

        assertEquals(List.of("-Xmx1g"), spec.jvmArgs());
        assertEquals(List.of("a"), spec.appArgs());
        assertEquals(Map.of("K", "v"), spec.env());
    }

    @Test
    void theCollectionsOfTheSpecCannotBeChanged()
    {
        JobSpec spec = app().jvmArgs(List.of("-Xmx1g")).appArgs(List.of("a")).env(Map.of("K", "v")).build();

        assertThrows(UnsupportedOperationException.class, () -> spec.jvmArgs().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> spec.appArgs().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> spec.env().put("x", "y"));
    }

    @Test
    void aBuilderCanBeUsedAgainAndTheSpecsDoNotInfluenceEachOther()
    {
        JobSpec.Builder builder = app().nprocs(2);

        JobSpec first = builder.build();
        JobSpec second = builder.nprocs(4).build();

        assertEquals(2, first.nprocs());
        assertEquals(4, second.nprocs());
    }

    @Test
    void anotherNumberOfProcessesKeepsTheRestOfTheJob()
    {
        JobSpec spec = JobSpec.builder().nprocs(2).device("smdev").jarName("/a/app.jar").className("my.Main").userClasspath("/x")
                .jvmArgs(List.of("-Xmx1g")).appArgs(List.of("a")).env(Map.of("K", "v")).tagOutput(true).cpuBinding(FMPJRuntimeUtil.CPU_BINDING_CORE)
                .displayBinding(true).psl(1000).devicePort(25000).wdir("/work").build();

        JobSpec other = spec.withNprocs(16);

        assertEquals(16, other.nprocs());
        assertEquals(2, spec.nprocs());
        assertEquals(spec.toString().replace("np=2", "np=16"), other.toString());
        assertEquals(spec.env(), other.env());
    }

    @Test
    void aJobNeedsAnApplication()
    {
        assertThrows(IllegalStateException.class, () -> JobSpec.builder().nprocs(2).build());
    }

    @Test
    void aJarIsAnApplicationToo()
    {
        assertEquals("/a/app.jar", JobSpec.builder().jarName("/a/app.jar").build().jarName());
    }

    @Test
    void theArgumentsOfTheApplicationAreJoinedWithSpacesOrAreNone()
    {
        assertEquals("a b c", app().appArgs(List.of("a", "b", "c")).build().appArgsString());
        assertNull(app().build().appArgsString());
    }

    @Test
    void theDescriptionNamesTheEnvironmentVariablesButDoesNotShowTheirValues()
    {
        String text = app().env(Map.of("PASSWORD", "s3cret")).build().toString();

        assertTrue(text.contains("PASSWORD"), text);
        assertFalse(text.contains("s3cret"), text);
        assertTrue(text.contains("class=examples.HelloWorld"), text);
    }
}
