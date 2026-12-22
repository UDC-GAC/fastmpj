package es.udc.gac.fastmpj.runtime.launcher;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The native code of the TM launcher finds these fields of the class by name and type when the library is loaded, and fails
 * to load if one is missing. The compiler cannot see that, and the library can only be run under PBS or TORQUE.
 */
class TMLauncherFieldsTest
{
    private static Class<?> typeOf(String name) throws NoSuchFieldException
    {
        Field field = TMLauncher.class.getDeclaredField(name);

        return field.getType();
    }

    @Test
    void theFieldsThatTheNativeCodeReadsAreThere() throws NoSuchFieldException
    {
        assertEquals(int.class, typeOf("argc"));
        assertEquals(String[].class, typeOf("argv"));
        assertEquals(String[].class, typeOf("env"));
        assertEquals(int.class, typeOf("lastPolled"));
    }
}
