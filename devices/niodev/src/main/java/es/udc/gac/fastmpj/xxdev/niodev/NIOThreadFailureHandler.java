package es.udc.gac.fastmpj.xxdev.niodev;

import java.lang.System.Logger.Level;
import java.util.function.IntConsumer;

/**
 * Ends the rank when a thread of the device dies of an exception that nobody caught. Without it only that thread
 * ends: the main thread of the rank keeps waiting for a message that will never arrive and the job hangs. The
 * process exits with 1, like {@code Comm.Abort}, so the runtime sees it and aborts the other ranks.
 */
class NIOThreadFailureHandler implements Thread.UncaughtExceptionHandler
{
    private static final System.Logger LOG = System.getLogger(NIOThreadFailureHandler.class.getName());

    private final IntConsumer exit;

    NIOThreadFailureHandler()
    {
        this(System::exit);
    }

    NIOThreadFailureHandler(IntConsumer exit)
    {
        this.exit = exit;
    }

    @Override
    public void uncaughtException(Thread thread, Throwable error)
    {
        LOG.log(Level.ERROR, "A thread of niodev failed, the job is aborted and this process exits with code 1: rank=" + NIODevice.myRank + ", thread=" + thread.getName(), error);
        System.err.println("Rank " + NIODevice.myRank + ": the thread <" + thread.getName() + "> of niodev failed, the job is aborted and this process exits with code 1: " + error);
        error.printStackTrace();
        System.out.flush();
        System.err.flush();
        exit.accept(1);
    }
}
