package es.udc.gac.fastmpj.runtime.starter;

import java.io.File;
import java.util.Arrays;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The binding of the ranks to cores. What hwloc can do depends on the machine (the jhwloc jar needs its native library and hwloc),
 * so each test runs only where it applies: both branches run when the tests are run with and without the library in
 * {@code java.library.path}.
 */
class CpuBindingTest
{
    private static boolean hwlocAvailable()
    {
        boolean available = JHwlocUtil.init() == 0;

        JHwlocUtil.destroy();

        return available;
    }

    private static String[] repeat(String value, int times)
    {
        String[] values = new String[times];

        Arrays.fill(values, value);

        return values;
    }

    @Test
    void withoutBindingEveryRankGetsNone()
    {
        assertArrayEquals(repeat("none", 3), FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, false, 3));
    }

    @Test
    void withoutRanksThereIsNoBinding()
    {
        assertArrayEquals(new String[0], FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, false, 0));
    }

    @Test
    void anUnknownPolicyMeansNoBinding()
    {
        assertArrayEquals(repeat("none", 2), FMPJStarter.getCPUBinding(12345, false, 2));
    }

    @Test
    void withoutHwlocBindingByCoreFallsBackToNone()
    {
        assumeFalse(hwlocAvailable());

        assertArrayEquals(repeat("none", 4), FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, false, 4));
    }

    @Test
    void withoutHwlocDisplayingTheBindingFallsBackToNone()
    {
        assumeFalse(hwlocAvailable());

        assertArrayEquals(repeat("none", 2), FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, true, 2));
        assertArrayEquals(repeat("none", 2), FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, true, 2));
    }

    @Test
    void withoutHwlocTheUserIsToldThatBindingByCoreIsIgnoredEveryTime()
    {
        assumeFalse(hwlocAvailable());

        for(int job = 0; job < 2; job++)
        {
            java.util.List<String> told = new java.util.ArrayList<>();

            FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, false, 2, told::add);

            assertEquals(1, told.size(), "job " + job);
            assertTrue(told.get(0).contains("CPU binding by core"), told.get(0));
            assertTrue(told.get(0).contains("libhwloc"), told.get(0));
        }
    }

    @Test
    void withoutHwlocDisplayingTheBindingIsToldToo()
    {
        assumeFalse(hwlocAvailable());

        java.util.List<String> told = new java.util.ArrayList<>();

        FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, true, 2, told::add);

        assertEquals(1, told.size());
        assertTrue(told.get(0).contains("-display-binding"), told.get(0));
    }

    @Test
    void withoutBindingNothingIsTold()
    {
        java.util.List<String> told = new java.util.ArrayList<>();

        FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, false, 2, told::add);

        assertEquals(0, told.size());
    }

    @Test
    void withHwlocNothingIsTold()
    {
        assumeTrue(hwlocAvailable());

        java.util.List<String> told = new java.util.ArrayList<>();

        FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, true, 2, told::add);

        assertEquals(0, told.size());
    }

    @Test
    void withHwlocTheRanksGoToConsecutiveCoresAndWrapAround()
    {
        assumeTrue(hwlocAvailable());

        JHwlocUtil.init();
        int cores = JHwlocUtil.getNumberOfCores();
        JHwlocUtil.destroy();

        int ranks = cores + 2;
        String[] binding = FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, false, ranks);
        String[] expected = new String[ranks];

        for(int i = 0; i < ranks; i++)
            expected[i] = "core:" + i % cores;

        assertTrue(cores > 0);
        assertArrayEquals(expected, binding);
    }

    @Test
    void withHwlocTheBindingCanBeDisplayed()
    {
        assumeTrue(hwlocAvailable());

        assertArrayEquals(new String[] { "core:0:true", "core:" + (Math.min(1, coresOf() - 1)) + ":true" }, FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, true, 2));
        assertArrayEquals(repeat("none:true", 2), FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, true, 2));
    }

    @Test
    void withHwlocTheRanksGetTheTopologyOfTheMachine()
    {
        assumeTrue(hwlocAvailable());

        FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_CORE, true, 1);

        String file = FMPJStarter.getTopologyFile();

        assertNotNull(file);
        assertTrue(new File(file).length() > 0, file);
    }

    @Test
    void withHwlocTheTopologyIsAlsoGivenWhenOnlyTheBindingIsDisplayed()
    {
        assumeTrue(hwlocAvailable());

        FMPJStarter.getCPUBinding(FMPJRuntimeUtil.CPU_BINDING_NONE, true, 1);

        String file = FMPJStarter.getTopologyFile();

        assertNotNull(file);
        assertTrue(new File(file).length() > 0, file);
    }

    @Test
    void hwlocCanBeStartedAgainAfterItIsDestroyed()
    {
        assumeTrue(hwlocAvailable());

        assertEquals(0, JHwlocUtil.init());
        assertEquals(0, JHwlocUtil.init());
        JHwlocUtil.destroy();
        assertEquals(0, JHwlocUtil.init());
        assertTrue(JHwlocUtil.getNumberOfCores() > 0);
        JHwlocUtil.destroy();
    }

    private static int coresOf()
    {
        JHwlocUtil.init();
        int cores = JHwlocUtil.getNumberOfCores();
        JHwlocUtil.destroy();

        return cores;
    }
}
