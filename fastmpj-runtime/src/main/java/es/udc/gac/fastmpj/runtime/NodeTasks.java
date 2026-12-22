package es.udc.gac.fastmpj.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * What the commands that work on many nodes use to do it: the work on the nodes overlaps up to a limit, and each result is reported
 * on the thread of the caller, in the order of the list, as soon as it and the ones before it are ready. So the output of a command
 * is the same as if the nodes were visited one after the other, and a slow node holds back the lines that follow it but not the work.
 */
final class NodeTasks
{
    private static final AtomicInteger THREADS = new AtomicInteger();

    private static final ThreadFactory FACTORY = task ->
    {
        // Daemon threads: a command that ends because of an error must not wait for the nodes that it gave up
        Thread thread = new Thread(task, "fmpj-node-" + THREADS.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    };

    private NodeTasks()
    {}

    /**
     * Runs {@code task} for every item, at most {@code maxParallel} at a time, and calls {@code reporter} with each result in the order
     * of the list. If a task or the reporter fails, the tasks that have not started do not, those that run are interrupted and the
     * exception comes out of this call.
     *
     * @throws FMPJRuntimeException the caller was interrupted (its interruption is kept), or a task threw a checked exception
     */
    static <T, R> void forEachOrdered(List<T> items, int maxParallel, Function<? super T, ? extends R> task, BiConsumer<? super T, ? super R> reporter)
    {
        if(maxParallel < 1)
            throw new IllegalArgumentException("maxParallel must be at least 1: " + maxParallel);

        if(items.isEmpty())
            return;

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(maxParallel, items.size()), FACTORY);

        try
        {
            List<Future<? extends R>> results = new ArrayList<>(items.size());

            for(T item : items)
                results.add(pool.submit(() -> task.apply(item)));

            for(int i = 0; i < items.size(); i++)
                reporter.accept(items.get(i), results.get(i).get());
        }
        catch(InterruptedException e)
        {
            Thread.currentThread().interrupt();
            throw new FMPJRuntimeException(e);
        }
        catch(ExecutionException e)
        {
            Throwable cause = e.getCause();

            if(cause instanceof RuntimeException)
                throw (RuntimeException) cause;

            if(cause instanceof Error)
                throw (Error) cause;

            throw new FMPJRuntimeException(cause);
        }
        finally
        {
            pool.shutdownNow();
        }
    }
}
