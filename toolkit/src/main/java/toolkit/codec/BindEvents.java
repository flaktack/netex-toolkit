package toolkit.codec;

import jakarta.xml.bind.ValidationEvent;
import jakarta.xml.bind.ValidationEventHandler;
import jakarta.xml.bind.ValidationEventLocator;
import noi.netex.diag.Tally;
import toolkit.util.Conf;
import toolkit.util.Log;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/// The [ValidationEventHandler] that counts what the JAXB RI swallows.
///
/// A lexical value that fails to parse into its bound type raises a `ValidationEvent`; the RI's
/// default handler returns true for `WARNING` and `ERROR`, unmarshalling continues, and the field
/// is left at its zero value. This counts those events and changes nothing else: the verdict is
/// delegated to whatever handler was installed before it, which is the RI's own default:
///
/// ```
/// unmarshal default:  WARNING -> true   ERROR -> true    FATAL_ERROR -> false
/// marshal   default:  WARNING -> false  ERROR -> false   FATAL_ERROR -> false
/// ```
///
/// The marshal side is already loud — any event becomes an exception — so installing this there is
/// for attribution.
///
/// The tally is bounded: at most [#SITE_CAP] distinct (side, scope, class, element, cause) sites
/// with {@value #SAMPLE_CAP} sample lexicals each. The event object itself is dropped, as the RI
/// does.
///
/// Not thread-safe per instance: one handler belongs to one `Unmarshaller`, which belongs to one
/// [FragmentCodec] or one loader stream, each single-threaded by contract. The counts are shared,
/// and are the running stage's: they live in the [Tally] of the stage the event is raised under,
/// whichever handler raised it, so a codec reused across two stages reports each stage's events to
/// that stage.
public final class BindEvents implements ValidationEventHandler {

    /// Distinct (side, scope, class, element, cause) sites retained before further events are
    /// counted only as dropped. `-Dtoolkit.bind.siteCap=N` raises it.
    public static final int SITE_CAP = Conf.intOf(Conf.BIND_SITE_CAP);
    /// Sample lexical values kept per site.
    public static final int SAMPLE_CAP = 3;

    /// One counted binding failure, as it can be identified at event time.
    public record Site(String side, String scope, String clazz, String element, String cause) {}

    private static final AtomicBoolean HOOKED = new AtomicBoolean();

    /// One stage's counts, a part of its [Tally].
    private static final class Counts {
        final LongAdder total = new LongAdder();
        final LongAdder dropped = new LongAdder();
        final Map<Site, SiteTally> sites = new ConcurrentHashMap<>();
        /// Total at the last [#report], so the safety net stays quiet about what was reported.
        final LongAdder reported = new LongAdder();
    }

    private static Counts counts() {
        return Tally.current().part(Counts.class, Counts::new);
    }

    private static final class SiteTally {
        final LongAdder count = new LongAdder();
        final Set<String> samples = new LinkedHashSet<>(4);

        synchronized void sample(String v) {
            if (v != null && samples.size() < SAMPLE_CAP) samples.add(v);
        }

        synchronized List<String> samplesCopy() {
            return new ArrayList<>(samples);
        }
    }

    // ------------------------------------------------------------------ instance

    private final String side;
    private final ValidationEventHandler delegate;
    private String scope = "-";
    private Class<?> clazz;
    private XMLStreamReader reader;

    private BindEvents(String side, ValidationEventHandler delegate) {
        this.side = side;
        this.delegate = delegate;
    }

    /// Wrap whatever handler `current` is — on a fresh RI unmarshaller or marshaller that is the
    /// implementation object itself, i.e. the default policy — so the verdict never changes.
    public static BindEvents unmarshalling(ValidationEventHandler current) {
        return new BindEvents("unmarshal", current);
    }

    /// As [#unmarshalling], for the marshal side.
    public static BindEvents marshalling(ValidationEventHandler current) {
        return new BindEvents("marshal", current);
    }

    /// The feed, zip member or store this handler's owner is currently reading — the "per feed"
    /// axis of the report. Unset reads as `-`.
    public void scope(String s) {
        this.scope = (s == null || s.isEmpty()) ? "-" : s;
    }

    /// The declared root type and the reader about to be consumed. There is no matching `clear()`.
    public void context(Class<?> c, XMLStreamReader r) {
        this.clazz = c;
        this.reader = r;
    }

    /// The loader's reader is per stream, not per element, so it is set once and only the declared
    /// type moves.
    public void reader(XMLStreamReader r) {
        this.reader = r;
    }

    /// The declared type of the object about to be bound — the loader's per-object half of
    /// [#context], paired with a [#reader] set once for the stream.
    public void binding(Class<?> c) {
        this.clazz = c;
    }

    @Override
    public boolean handleEvent(ValidationEvent e) {
        try {
            record(e);
        } catch (RuntimeException ignored) {
            // Counting is best-effort.
            counts().dropped.increment();
        }
        return delegate.handleEvent(e);
    }

    private void record(ValidationEvent e) {
        Counts counts = counts();
        counts.total.increment();
        Site site = new Site(side, scope,
                clazz == null ? "-" : clazz.getSimpleName(),
                elementAt(reader),
                cause(e));
        SiteTally t = counts.sites.get(site);
        if (t == null) {
            if (counts.sites.size() >= SITE_CAP) {
                counts.dropped.increment();
                return;
            }
            t = counts.sites.computeIfAbsent(site, k -> new SiteTally());
        }
        t.count.increment();
        t.sample(e.getMessage());
        arm();
    }

    /// The offending element, from the reader the RI is standing on: when a lexical conversion
    /// fails the StAX reader is on that element's `END_ELEMENT`.
    private static String elementAt(XMLStreamReader r) {
        if (r == null) return "-";
        try {
            int ev = r.getEventType();
            if (ev == XMLStreamConstants.START_ELEMENT || ev == XMLStreamConstants.END_ELEMENT) {
                return r.getName().toString();
            }
        } catch (RuntimeException ignored) {
            // no location: the count still stands
        }
        return "-";
    }

    /// The linked exception's type, or the severity — never the value, which is unbounded.
    private static String cause(ValidationEvent e) {
        Throwable t = e.getLinkedException();
        if (t != null) return t.getClass().getSimpleName();
        ValidationEventLocator l = e.getLocator();
        return "severity" + e.getSeverity() + (l == null ? "" : "@" + l.getLineNumber() + ":"
                + l.getColumnNumber());
    }

    // ------------------------------------------------------------------ the report

    /// Every event counted under the current stage, on every binding site.
    public static long total() {
        return counts().total.sum();
    }

    /// Events counted but not attributed (site cap reached, or the tally itself threw).
    public static long dropped() {
        return counts().dropped.sum();
    }

    /// The tally, highest count first.
    public static List<Map.Entry<Site, Long>> sites() {
        List<Map.Entry<Site, Long>> out = new ArrayList<>();
        for (Map.Entry<Site, SiteTally> e : counts().sites.entrySet()) {
            out.add(Map.entry(e.getKey(), e.getValue().count.sum()));
        }
        out.sort(Comparator.<Map.Entry<Site, Long>, Long>comparing(Map.Entry::getValue,
                Comparator.reverseOrder()).thenComparing(x -> x.getKey().toString()));
        return out;
    }

    /// Sample lexicals recorded for a site (at most {@value #SAMPLE_CAP}).
    public static List<String> samples(Site s) {
        SiteTally t = counts().sites.get(s);
        return t == null ? List.of() : t.samplesCopy();
    }

    /// The per-run summary, with no flag to switch it on. Clean data still prints one INFO line; a
    /// run that lost values prints one WARNING per site.
    ///
    /// The counts are the current stage's, so a host running several stages in one JVM, each under
    /// its own [Tally], reports each stage's events once; [#reset] scopes a count to one sweep.
    public static void report(String tag) {
        Counts counts = counts();
        long total = counts.total.sum();
        counts.reported.reset();
        counts.reported.add(total);
        if (total == 0) {
            Log.info("[%s] jaxb bind events: 0 (no value failed to parse into its bound type)", tag);
            return;
        }
        List<Map.Entry<Site, Long>> sites = sites();
        Log.warn("[%s] jaxb bind events: %,d over %d site(s) — a source value did not parse into "
                + "its bound type; JAXB raised, the field was left empty and the run continued "
                , tag, total, sites.size());
        for (Map.Entry<Site, Long> e : sites) {
            Site s = e.getKey();
            List<String> ex = samples(s);
            Log.warn("[%s]   %-9s %s · %s · %s · %s ×%,d%s", tag, s.side(), s.scope(), s.clazz(),
                    s.element(), s.cause(), e.getValue(),
                    ex.isEmpty() ? "" : "  e.g. " + ex);
        }
        long dropped = counts.dropped.sum();
        if (dropped > 0) {
            Log.warn("[%s]   %,d event(s) counted but not attributed (site cap %d reached)",
                    tag, dropped, SITE_CAP);
        }
    }

    /// Arm the at-exit safety net once, on the first event, so clean data installs no hook. It
    /// covers a driver that never calls [#report], `System.exit` paths, and an event counted into a
    /// stage after the stage reported: every tally whose events outnumber what it reported is
    /// reported under its own stage's name.
    private static void arm() {
        if (HOOKED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                for (Tally t : Tally.all()) {
                    Counts c = t.peek(Counts.class);
                    if (c == null || c.total.sum() == c.reported.sum()) continue;
                    ScopedValue.where(Tally.CURRENT, t).run(() -> report("bind-events " + t.tag()));
                }
            }, "bind-events-report"));
        }
    }

    /// Drop the current stage's counters. For tests, and for a tool that measures one sweep at a
    /// time.
    public static void reset() {
        Counts counts = counts();
        counts.total.reset();
        counts.dropped.reset();
        counts.reported.reset();
        counts.sites.clear();
    }
}
