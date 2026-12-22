package es.udc.gac.fastmpj.runtime;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shutdown hook turns off the output of the commands while the main thread may be printing it, and the number of retries
 * of the boot never changes: the switches are volatile and the constant is final.
 */
class OutputSwitchesTest
{
    private static Field field(Class<?> owner, String name) throws NoSuchFieldException
    {
        return owner.getDeclaredField(name);
    }

    @Test
    void theSwitchesThatTheShutdownHookChangesAreVolatile() throws Exception
    {
        assertTrue(Modifier.isVolatile(field(FMPJTrace.class, "OUTPUT").getModifiers()), "FMPJTrace.OUTPUT");
        assertTrue(Modifier.isVolatile(field(FMPJAllExit.class, "DETAILED_OUTPUT").getModifiers()), "FMPJAllExit.DETAILED_OUTPUT");
    }

    @Test
    void theNumberOfBootRetriesIsFinal() throws Exception
    {
        assertTrue(Modifier.isFinal(field(FMPJBoot.class, "MAX_NUM_RETRIES").getModifiers()), "FMPJBoot.MAX_NUM_RETRIES");
    }
}
