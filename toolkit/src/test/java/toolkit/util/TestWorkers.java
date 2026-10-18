package toolkit.util;

// toolkit.util.Workers: what every thread the toolkit starts has in common, and the scan that keeps
// every thread start in the toolkit going through it.

import org.junit.jupiter.api.Test;
import toolkit.Sources;
import toolkit.test.Check;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TestWorkers {

    @Test
    public void testPoolThreadsAreNamedDaemons() throws Exception {
        ExecutorService pool = Workers.pool("test-pool", 2);
        try {
            Future<String> name = pool.submit(() -> Thread.currentThread().getName());
            Future<Boolean> daemon = pool.submit(() -> Thread.currentThread().isDaemon());
            Check.that(name.get().matches("test-pool-[12]"), "named prefix-N: " + name.get());
            Check.that(daemon.get(), "a daemon, so no pool holds the JVM open");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void testRunAllRunsEveryTaskAndJoins() throws Exception {
        boolean[] ran = new boolean[3];
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < ran.length; i++) {
            int k = i;
            tasks.add(() -> ran[k] = true);
        }
        Workers.runAll("test-all", tasks);
        for (boolean r : ran) Check.that(r, "every task ran before runAll returned");
    }

    @Test
    public void testRunAllThrowsTheFirstFailureWithTheRestSuppressed() throws Exception {
        java.util.concurrent.CountDownLatch first = new java.util.concurrent.CountDownLatch(1);
        boolean[] lastRan = new boolean[1];
        List<Runnable> tasks = List.of(
                () -> {
                    first.countDown();
                    throw new IllegalStateException("first");
                },
                () -> {
                    try {
                        first.await();
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                    throw new IllegalArgumentException("second");
                },
                () -> lastRan[0] = true);
        try {
            Workers.runAll("test-fail", tasks);
            Check.that(false, "a failing task fails runAll");
        } catch (ExecutionException e) {
            Check.equals("first", e.getCause().getMessage(), "the first failure is the cause");
            Check.equals(1, e.getCause().getSuppressed().length, "the later one is suppressed onto it");
            Check.equals("second", e.getCause().getSuppressed()[0].getMessage(), "and is the second");
        }
        Check.that(lastRan[0], "a failure does not stop the other tasks");
    }

    /// The thread starts the scan admits outside Workers: the shutdown hooks, which run no stage's
    /// work.
    private static final List<String> HOOKS = List.of("toolkit/codec/BindEvents.java");

    private static final Pattern THREAD_START = Pattern.compile(
            "new Thread\\(|Executors\\.new|Thread\\.of(Platform|Virtual)\\(|\\.parallelStream\\(");

    @Test
    public void testEveryThreadStartGoesThroughWorkers() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path p : Sources.all(TestWorkers::outOfScope)) {
            String s = p.toString().replace('\\', '/');
            if (s.endsWith("toolkit/util/Workers.java")) continue;
            if (HOOKS.stream().anyMatch(s::endsWith)) continue;
            String text = Sources.read(p);
            Matcher m = THREAD_START.matcher(text);
            while (m.find()) {
                int line = 1 + (int) text.substring(0, m.start()).chars().filter(c -> c == '\n').count();
                found.add(Sources.root().relativize(p) + ":" + line + " " + m.group());
            }
        }
        Check.equals(List.of(), found,
                "every thread the library starts goes through toolkit.util.Workers");
    }

    /// The library's own trees. The tests and tools/ start threads of their own, outside any stage.
    private static boolean outOfScope(Path p) {
        String s = p.toString().replace('\\', '/');
        return !(s.contains("/toolkit/src/main/java/") || s.contains("/model/src/main/java/"));
    }
}
