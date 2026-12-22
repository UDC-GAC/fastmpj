package es.udc.gac.fastmpj.it.harness;

import java.io.IOException;

/**
 * SIGSTOP, SIGCONT and SIGHUP, which Java cannot send: a stopped process keeps its sockets open and answers nothing, which is
 * what a machine that has crashed or lost its network looks like to the other end of a connection (no FIN, no reset).
 */
public final class Signals
{
    private Signals()
    {}

    public static void stop(ProcessHandle process)
    {
        send("STOP", process);
    }

    public static void resume(ProcessHandle process)
    {
        send("CONT", process);
    }

    /** SIGHUP, which a terminal or an ssh session sends to its processes when it ends. */
    public static void hangUp(ProcessHandle process)
    {
        send("HUP", process);
    }

    private static void send(String signal, ProcessHandle process)
    {
        try
        {
            int exit = new ProcessBuilder("kill", "-" + signal, String.valueOf(process.pid())).inheritIO().start().waitFor();

            if(exit != 0)
                throw new IllegalStateException("kill -" + signal + " " + process.pid() + " ended with " + exit);
        }
        catch(IOException e)
        {
            throw new IllegalStateException(e);
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
