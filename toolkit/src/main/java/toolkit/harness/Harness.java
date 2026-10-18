package toolkit.harness;

import noi.netex.diag.Tally;
import toolkit.store.AbstractLmdbStore;
import toolkit.store.Store;
import toolkit.util.Conf;
import toolkit.util.Log;
import toolkit.util.Strictness;

import java.util.Map;

/// The tail every driver sandwich runs, in one place.
final class Harness {

    private Harness() {}

    /// A stage's body, as the harness runs it.
    @FunctionalInterface
    interface StageOp {
        void run() throws Exception;
    }

    /// Run `body` as the stage `tag`, under a [Tally] of its own: what [#finish] reports and gates
    /// on is what this stage counted, whatever ran before it in the JVM. The threads the stage
    /// starts count into the same tally, through [toolkit.util.Workers].
    static void stage(String tag, StageOp body) throws Exception {
        ScopedValue.where(Tally.CURRENT, new Tally(tag)).call(() -> {
            body.run();
            return null;
        });
    }

    /// The common close-out: what the run read loosely, what failed to bind, and the policy it ran
    /// under. Called after the store is closed, so it reports on the whole stage.
    static void finish(String tag) {
        AbstractLmdbStore.reportRefFallbacks(tag);
        toolkit.codec.BindEvents.report(tag);
        Strictness.require(Strictness.BIND_EVENTS, "bindEvents", toolkit.codec.BindEvents.total(),
                tag, "source values did not parse into their bound type and were left empty");
        // The half BindEvents cannot see: an unparseable date/time becomes a carrier, the adapter
        // returns an object, no ValidationEvent is raised and the line above counts zero.
        Log.info("[%s] unparsed date/time values: %s", tag, noi.netex.time.UnparsedTally.summary());
        Strictness.require(Strictness.UNPARSED_TIME, "unparsedTime",
                noi.netex.time.UnparsedTally.total(), tag,
                // The bytes are unchanged: an unparsed carrier re-marshals verbatim. What is lost
                // is the value, at every arithmetic site, silently.
                "date/time values did not parse and are held as raw text, so every "
                + "toLocalTime()/toLocalDateTime()/toDuration() on them returns null");
        Strictness.report();
        // What the run was configured with, plus any undeclared -Dtoolkit.*. Here rather than at
        // startup because every driver passes through this method.
        Conf.report();
        Conf.checkUnknown();
    }

    /// Embedded ids more than one live container claims, on a store that is still open.
    ///
    /// Reported per stage so the stage that introduced one is the stage that names it, rather than
    /// once at the end of a chain.
    ///
    /// Silent unless the index is complete for the store's own scope: a created-but-unfed index
    /// measures nothing, and a line claiming zero would say it had been looked for.
    static void reportEmbeddedDuplicates(String tag, Store store) {
        if (!(store instanceof AbstractLmdbStore lmdb)) return;
        Store.EmbeddedDuplicates dup;
        try (toolkit.store.Txn txn = store.roTxn()) {
            if (!lmdb.embeddingIndexComplete(txn)) return;
            dup = store.duplicateEmbeddedIds(txn, 3);
        }
        if (dup.ids() == 0) {
            Log.info("[%s] embedded ids claimed by two containers: 0", tag);
            return;
        }
        Strictness.require(Strictness.EMBEDDED_DUPLICATES, "embeddedDuplicates", dup.ids(), tag,
                "embedded ids are each claimed by more than one live container, so the reference "
                + "to one resolves to whichever container resolveEmbeddings reaches first (e.g. "
                + String.join("; ", dup.examples()) + ")");
    }

    /// "`<verb> N objects: Class n, Class n, …`", highest count first, or a stated no-op.
    ///
    /// Row counts cannot answer this for a stage that rewrites in place: the store's size is
    /// identical whether it rewrote everything or nothing.
    ///
    /// @param zeroNote what to say when nothing was written; null to stay silent
    static void reportInserted(String tag, Store store, String verb, String zeroNote) {
        if (!(store instanceof AbstractLmdbStore lmdb)) return;
        long total = lmdb.insertedTotal();
        if (total == 0) {
            if (zeroNote != null) Log.info("[%s] %s", tag, zeroNote);
            return;
        }
        Log.info("[%s] %s %,d objects: %s", tag, verb, total, oneLine(lmdb.insertedByClass()));
    }

    /// The clone half, counted apart — see [DbToDb] for why summing them would mislead.
    static void reportCloned(String tag, Store store) {
        if (!(store instanceof AbstractLmdbStore lmdb)) return;
        long cloned = lmdb.clonedTotal();
        if (cloned > 0) {
            Log.info("[%s] cloned %,d objects: %s", tag, cloned, oneLine(lmdb.clonedByClass()));
        }
    }

    private static String oneLine(Map<String, Long> byClass) {
        StringBuilder sb = new StringBuilder();
        byClass.forEach((name, n) ->
                sb.append(sb.isEmpty() ? "" : ", ").append(name).append(' ')
                  .append(String.format("%,d", n)));
        return sb.toString();
    }
}
