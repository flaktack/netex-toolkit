package toolkit.harness;

import toolkit.store.ServiceDays;
import toolkit.util.Conf;
import toolkit.util.Log;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;

/// What one harness stage did, as data: the numbers its log lines carry, handed to every registered
/// [Sink] when the stage closes out.
///
/// A sink decides where a report goes and in what shape. With no sink registered, none is built.
///
/// @param tag          the stage tag
/// @param store        the store the stage wrote, or read for an export; null if it touched none
/// @param seconds      wall time from the stage's start to its close-out
/// @param added        objects the stage inserted under a key the store did not hold, each once,
///                     by class name
/// @param rewritten    rows held before the stage that it overwrote, each once, by class name
/// @param cloned       rows copied verbatim this stage, by class name
/// @param stored       rows the store holds at the end of the stage, by class name
/// @param serviceDays  the first and last day the store's calendar names; null when it names none
/// @param phases       wall seconds of the stage's named phases, in the order they ran
/// @param counts       named counters: what the stage tolerated, and what its driver reported
/// @param peakRssBytes the process's peak RSS so far; -1 if unreadable
/// @param maxHeapBytes the heap ceiling the JVM runs under
public record StepReport(String tag, Path store, double seconds,
                         Map<String, Long> added, Map<String, Long> rewritten,
                         Map<String, Long> cloned,
                         Map<String, Long> stored, ServiceDays serviceDays,
                         Map<String, Double> phases,
                         Map<String, Long> counts, long peakRssBytes, long maxHeapBytes) {

    /// Where reports go. Found three ways: [ServiceLoader], a class name in
    /// `-Dtoolkit.report.sinks`, and [#addSink]. The second is for a source-launched program, which
    /// has no `META-INF/services` to declare one in; the class is loaded through the context class
    /// loader, so it may be a source file beside the driver.
    ///
    /// A sink that throws is logged and skipped. It never fails the stage.
    @FunctionalInterface
    public interface Sink {
        void accept(StepReport report) throws Exception;
    }

    private static final List<Sink> ADDED = new CopyOnWriteArrayList<>();
    private static volatile List<Sink> discovered;

    public static void addSink(Sink sink) {
        ADDED.add(Objects.requireNonNull(sink));
    }

    public static void removeSink(Sink sink) {
        ADDED.remove(sink);
    }

    static boolean wanted() {
        return !ADDED.isEmpty() || !discovered().isEmpty();
    }

    /// `phases` with the part of `seconds` none of them covers added as `other`, when there is one.
    public static Map<String, Double> withOther(Map<String, Double> phases, double seconds) {
        double named = 0;
        for (double v : phases.values()) named += v;
        double other = seconds - named;
        if (other < 0.0005) return phases;
        Map<String, Double> out = new LinkedHashMap<>(phases);
        out.merge("other", other, Double::sum);
        return out;
    }

    /// Hand `report` to every sink. The harness calls this from its close-out; a stage the harness
    /// does not run calls it to report the same way.
    public static void publish(StepReport report) {
        List<Sink> all = new ArrayList<>(discovered());
        all.addAll(ADDED);
        for (Sink sink : all) {
            try {
                sink.accept(report);
            } catch (Exception | LinkageError e) {
                Log.warn("[%s] report sink %s failed: %s", report.tag(), sink.getClass().getName(), e);
            }
        }
    }

    private static List<Sink> discovered() {
        List<Sink> d = discovered;
        if (d != null) return d;
        synchronized (StepReport.class) {
            if (discovered == null) discovered = List.copyOf(discover());
            return discovered;
        }
    }

    private static List<Sink> discover() {
        List<Sink> out = new ArrayList<>();
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        try {
            ServiceLoader.load(Sink.class, cl).forEach(out::add);
        } catch (ServiceConfigurationError e) {
            Log.warn("[report] a ServiceLoader sink failed to load: %s", e);
        }
        String names = Conf.strOf(Conf.REPORT_SINKS);
        if (names == null) return out;
        for (String name : names.split(",")) {
            name = name.trim();
            if (name.isEmpty()) continue;
            try {
                out.add(Class.forName(name, true, cl).asSubclass(Sink.class)
                        .getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException | ClassCastException | LinkageError e) {
                Log.warn("[report] sink %s not loaded: %s", name, e);
            }
        }
        return out;
    }
}
