package es.udc.gac.fastmpj.it;

import java.util.List;
import java.util.Optional;

import es.udc.gac.fastmpj.it.harness.Coverage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The agent of the coverage profile reaches the ranks as a JVM argument of fmpjrun; without the profile nothing changes. */
class CoverageTest
{
    @Test
    void withoutAnAgentThereAreNoArguments()
    {
        assertEquals(List.of(), Coverage.jvmArguments(null));
        assertEquals(List.of(), Coverage.jvmArguments(""));
        assertEquals(List.of(), Coverage.jvmArguments("   "));
    }

    @Test
    void theAgentIsAJvmArgumentForTheRanks()
    {
        String agent = "-javaagent:/m2/org.jacoco.agent-0.8.15-runtime.jar=destfile=/t/jacoco.exec,append=true,includes=mpi.*:es.udc.gac.fastmpj.xxdev.*";

        assertEquals(List.of(agent), Coverage.jvmArguments(agent));
    }

    @Test
    void aPropertyThatMavenDidNotResolveIsNotAnAgent()
    {
        assertEquals(List.of(), Coverage.jvmArguments("${fastmpj.it.agent}"));
    }

    @Test
    void theCommandsOfTheRuntimeAreMeasuredWithTheAgentAndTheDefaultOptions()
    {
        String agent = "-javaagent:/m2/org.jacoco.agent-0.8.15-runtime.jar=destfile=/t/jacoco.exec,append=true";

        assertEquals("-Xms64M -Xmx512M " + agent, Coverage.daemonJvmOptions(agent).orElseThrow());
    }

    @Test
    void withoutAnAgentTheOptionsOfTheRuntimeAreLeftAlone()
    {
        assertEquals(Optional.empty(), Coverage.daemonJvmOptions(null));
        assertEquals(Optional.empty(), Coverage.daemonJvmOptions("${fastmpj.it.agent}"));
    }
}
