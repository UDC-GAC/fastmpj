package es.udc.gac.fastmpj.it.apps;

/** Class that {@link JarApp} loads from the jar named in the {@code Class-Path} of its manifest. */
public class Dep
{
    public static String message()
    {
        return "dep-loaded";
    }
}
