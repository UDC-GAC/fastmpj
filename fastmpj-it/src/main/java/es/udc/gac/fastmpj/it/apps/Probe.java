package es.udc.gac.fastmpj.it.apps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import mpi.MPI;

/**
 * MPJ application with one behavior per first argument, to provoke what the runtime has to
 * handle: output of all shapes, ranks that sleep, fail or die. Every mode finishes with
 * {@code MPI.Finalize()} unless it is meant to fail.
 */
public class Probe
{
    public static void main(String[] args) throws Exception
    {
        String mode = args.length > 0 ? args[0] : "quick";
        int seconds = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        // The second argument of the modes that end a rank with an error code
        int code = seconds;

        MPI.Init(args);
        int rank = MPI.COMM_WORLD.Rank();

        switch(mode)
        {
            case "quick":
                System.out.println("quick " + rank);
                break;

            case "sleep":
                System.out.println("start " + rank);
                Thread.sleep(seconds * 1000L);
                System.out.println("end " + rank);
                break;

            // Carriage returns, line feeds and both, and a last line without terminator
            case "crlf":
                System.out.print("a" + rank + "\r\nb" + rank + "\rc" + rank + "\n");
                break;

            case "nonl":
                System.out.print("last-no-newline-" + rank);
                break;

            // Half a line, and then work for a while
            case "partial":
                System.out.print("partial-no-newline ");
                System.out.flush();
                Thread.sleep(seconds * 1000L);
                System.out.println("end " + rank);
                break;

            case "longline":
                System.out.println("L" + "x".repeat(100_000));
                System.out.println("after-long " + rank);
                break;

            case "flood":
                for(int i = 0; i < 100_000; i++)
                    System.out.println("flood " + rank + " " + i);
                break;

            // Where the rank runs: the installation it got (-Dfmpj.home), the class path of its JVM and what only a test wrapper of java sets
            case "where":
                System.out.println("where " + rank + " home=<" + System.getProperty("fmpj.home") + "> wrapper=<" + System.getProperty("test.java.wrapper")
                        + "> classpath=<" + System.getProperty("java.class.path") + ">");
                break;

            // The options of the JVM of the rank, to see what the runtime put in its command line
            case "jvmargs":
                System.out.println("jvmargs " + rank + " feature=" + Runtime.version().feature() + " " + java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
                break;

            // The text that the runtime uses internally to mark the end of a rank
            case "exittext":
                System.out.println("log: FMPJ_EXIT in the message");
                Thread.sleep(500);
                System.out.println("after " + rank);
                break;

            // Rank 1 ends with an error code after printing; the others wait a bit
            case "fail":
                if(rank == 1)
                {
                    System.out.println("rank 1 failing");
                    System.exit(3);
                }
                Thread.sleep(seconds * 1000L);
                System.out.println("rank " + rank + " survived");
                break;

            // Rank 1 throws; rank 0 waits for a message that never arrives
            case "die":
                if(rank == 1)
                    throw new RuntimeException("rank 1 dies");

                System.out.println("rank 0 waiting for rank 1");
                MPI.COMM_WORLD.Recv(new int[1], 0, 1, MPI.INT, 1, 0);
                break;

            // Rank 1 ends with the exit code of the second argument; the others would stay for 20 s
            case "exit":
                if(rank == 1)
                {
                    System.out.println("rank 1 exiting with code " + code);
                    System.out.flush();
                    System.exit(code);
                }
                waitForTheAbort(rank);
                break;

            // Rank 1 aborts the job with the code of the second argument
            case "abort":
                if(rank == 1)
                {
                    System.out.println("rank 1 aborting with code " + code);
                    System.out.flush();
                    MPI.COMM_WORLD.Abort(code);
                }
                waitForTheAbort(rank);
                break;

            // Rank 1 is killed by SIGKILL (the whole JVM with smdev)
            case "kill":
                if(rank == 1)
                {
                    System.out.println("rank 1 killing itself");
                    System.out.flush();
                    // A JVM cannot destroy itself (ProcessHandle.current().destroyForcibly() throws), so a shell does it
                    new ProcessBuilder("kill", "-9", String.valueOf(ProcessHandle.current().pid())).start().waitFor();
                    Thread.sleep(10_000);
                }
                waitForTheAbort(rank);
                break;

            // With three ranks: rank 1 fails at once with code 5, rank 2 would fail later with code 6
            case "first":
                if(rank == 1)
                {
                    System.out.println("rank 1 exiting with code 5");
                    System.out.flush();
                    System.exit(5);
                }
                if(rank == 2)
                {
                    Thread.sleep(3000);
                    System.out.println("rank 2 exiting with code 6");
                    System.out.flush();
                    System.exit(6);
                }
                waitForTheAbort(rank);
                break;

            // Rank 1 finishes at once and the others work for a while: that is not a failure
            case "early":
                if(rank != 1)
                    Thread.sleep(seconds * 1000L);
                System.out.println("end " + rank);
                break;

            // The CPUs that the thread of the rank may run on (Linux), to see the CPU binding that the runtime applied
            case "affinity":
                System.out.println("affinity " + rank + " " + allowedCpus());
                break;

            default:
                throw new IllegalArgumentException("unknown mode " + mode);
        }

        MPI.Finalize();
    }

    private static String allowedCpus() throws IOException
    {
        for(String line : Files.readAllLines(Path.of("/proc/thread-self/status")))
        {
            if(line.startsWith("Cpus_allowed_list:"))
                return line.substring("Cpus_allowed_list:".length()).trim();
        }

        throw new IllegalStateException("Cpus_allowed_list is not in /proc/thread-self/status");
    }

    /** What a rank does when another one fails: nothing, until the runtime kills it. Surviving means that it did not. */
    private static void waitForTheAbort(int rank) throws InterruptedException
    {
        Thread.sleep(20_000);
        System.out.println("rank " + rank + " survived");
    }
}
