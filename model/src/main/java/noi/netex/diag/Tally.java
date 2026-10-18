package noi.netex.diag;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

/// What one stage counted: the per-run counters a stage reports and is judged on, held per stage
/// instead of per JVM.
///
/// A counter keeps its state in a part of the tally its code is running under, [#current], so two
/// stages run one after the other in one JVM each report and are judged on their own counts. The
/// harness binds a fresh tally around each stage; code that runs under none — a test, a tool —
/// counts into [#JVM], which is what every counter was before.
///
/// The parts are keyed by a class the counter owns, so this type knows none of them: it lives below
/// both the model's date/time carriers and the toolkit's binding handler, which count into it.
public final class Tally {

    /// The tally the running stage counts into. Bound by the harness around each stage, and carried
    /// onto the threads a stage starts.
    public static final ScopedValue<Tally> CURRENT = ScopedValue.newInstance();

    private static final Queue<Tally> ALL = new ConcurrentLinkedQueue<>();

    /// What is counted outside any stage.
    public static final Tally JVM = new Tally("jvm");

    private final String tag;
    private final Map<Class<?>, Object> parts = new ConcurrentHashMap<>();

    /// A fresh tally for the stage `tag` names.
    public Tally(String tag) {
        this.tag = tag;
        ALL.add(this);
    }

    /// The tally of the stage this code runs under, else [#JVM].
    public static Tally current() {
        return CURRENT.orElse(JVM);
    }

    /// Every tally made in this JVM, [#JVM] first: a safety net reporting at exit looks at each.
    public static List<Tally> all() {
        return new ArrayList<>(ALL);
    }

    /// The stage this tally belongs to.
    public String tag() {
        return tag;
    }

    /// The part `key` names, made by `make` the first time it is asked for.
    public <T> T part(Class<T> key, Supplier<T> make) {
        return key.cast(parts.computeIfAbsent(key, k -> make.get()));
    }

    /// The part `key` names, or null if nothing has counted into it.
    public <T> T peek(Class<T> key) {
        return key.cast(parts.get(key));
    }
}
