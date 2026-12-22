package es.udc.gac.fastmpj.runtime;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FMPJBootTest
{
    private static final String HINT = "look at the error file of the job";

    @Test
    void withoutAnyClueTheTimeoutSaysThatTheCauseIsUnknown()
    {
        assertEquals("is not possible! (Timeout Exceeded. Unknown error)\n", FMPJBoot.timeoutMessage(null, null));
        assertEquals("is not possible! (Timeout Exceeded. Unknown error)\n", FMPJBoot.timeoutMessage("", null));
    }

    @Test
    void theLauncherThatCannotSayWhyAddsWhereToLook()
    {
        assertEquals("is not possible! (Timeout Exceeded. " + HINT + ")\n", FMPJBoot.timeoutMessage(null, HINT));
        assertEquals("is not possible! (Timeout Exceeded. " + HINT + ")\n", FMPJBoot.timeoutMessage("", HINT));
    }

    @Test
    void anErrorThatTheLauncherKnowsIsNotHiddenByTheHint()
    {
        assertEquals("is not possible! (Timeout Exceeded. Error: spawn failed)\n", FMPJBoot.timeoutMessage("spawn failed", HINT));
        assertEquals("is not possible! (Timeout Exceeded. Error: spawn failed)\n", FMPJBoot.timeoutMessage("spawn failed", null));
    }
}
