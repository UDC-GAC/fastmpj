package es.udc.gac.fastmpj.it.apps;

/**
 * Prints what the runtime handed to a rank, to check how the command line was split: every argument,
 * the system properties named by {@code -Decho.props=a,b} and the environment variables named by
 * {@code -Decho.env=A,B}. It does not use MPI, so it also ends when it is the only rank.
 */
public class Echo
{
    public static void main(String[] args)
    {
        for(int i = 0; i < args.length; i++)
            System.out.println("arg " + i + " [" + args[i] + "]");

        for(String name : names("echo.props"))
            System.out.println("prop " + name + "=" + System.getProperty(name));

        for(String name : names("echo.env"))
            System.out.println("env " + name + "=" + System.getenv(name));
    }

    private static String[] names(String property)
    {
        String value = System.getProperty(property);
        return value == null ? new String[0] : value.split(",");
    }
}
