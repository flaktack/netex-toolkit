package toolkit.util;

import noi.netex.diag.Tally;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/// Every thread the toolkit starts, started here.
///
/// A task handed to another thread loses whatever the submitting thread had in scope, and a
/// thread started anywhere else would lose it silently. So the three shapes the toolkit uses —
/// a pool, a factory for one, and a fan-out joined on the spot — all go through [#bind], which is
/// the one place that decides what a task carries across: the stage's [Tally], so what a worker
/// counts is counted to the stage that started it.
///
/// The threads are daemons, named `prefix-N`: none may hold the JVM open, and a stack dump names
/// the stage that started them.
public final class Workers {

    private Workers() {}

    /// `body`, to be run on another thread in the scope of the thread calling this.
    public static Runnable bind(Runnable body) {
        return bound(Tally.current(), body);
    }

    /// `body`, to be run on another thread in the scope of the thread calling this.
    public static <T> Callable<T> bind(Callable<T> body) {
        Tally tally = Tally.current();
        return () -> ScopedValue.where(Tally.CURRENT, tally).call(body::call);
    }

    private static Runnable bound(Tally tally, Runnable body) {
        return () -> ScopedValue.where(Tally.CURRENT, tally).run(body);
    }

    /// Daemon threads named `prefix-1`, `prefix-2`, …, each running its body in the scope of the
    /// thread that created the factory — not of whichever thread a pool happens to create a worker
    /// on.
    public static ThreadFactory factory(String prefix) {
        Tally tally = Tally.current();
        AtomicInteger seq = new AtomicInteger();
        return r -> {
            Thread t = new Thread(bound(tally, r), prefix + "-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    /// A fixed pool of `n` threads from [#factory]. The caller shuts it down.
    public static ExecutorService pool(String prefix, int n) {
        return Executors.newFixedThreadPool(n, factory(prefix));
    }

    /// Run each task on a thread of its own and join them all.
    ///
    /// Every task runs to its end even when another fails. The first failure is the cause of the
    /// [ExecutionException] thrown; any later one is suppressed onto it. An interrupt while
    /// joining is thrown at once, with the tasks still running.
    public static void runAll(String prefix, List<Runnable> tasks)
            throws InterruptedException, ExecutionException {
        ThreadFactory tf = factory(prefix);
        Throwable[] failure = new Throwable[1];
        List<Thread> threads = new ArrayList<>(tasks.size());
        for (Runnable task : tasks) {
            Thread t = tf.newThread(() -> {
                try {
                    task.run();
                } catch (Throwable e) {
                    synchronized (failure) {
                        if (failure[0] == null) failure[0] = e;
                        else failure[0].addSuppressed(e);
                    }
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) t.join();
        synchronized (failure) {
            if (failure[0] != null) throw new ExecutionException(failure[0]);
        }
    }
}
