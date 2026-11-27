package toolkit.harness;

import org.junit.jupiter.api.Test;
import toolkit.load.ZipLoad;
import toolkit.store.Store;
import toolkit.store.Stores;
import toolkit.store.Txn;
import toolkit.test.Check;
import toolkit.test.TestStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class TestStepReport {

    private static Path feed(TestStore ts) throws Exception {
        Path xml = ts.tempPath("feed.xml");
        Files.writeString(xml, TestStore.SKELETON.replace("__FRAMES__",
                "<ServiceFrame id=\"sf\" version=\"1\"><lines>"
                + "<Line id=\"line:1\" version=\"1\"><Name>L</Name></Line>"
                + "<Line id=\"line:2\" version=\"1\"><Name>M</Name></Line>"
                + "</lines></ServiceFrame>"));
        return xml;
    }

    @Test
    void testALoadReportsWhatItWroteAndWhatTheStoreHolds(TestStore ts) throws Exception {
        List<StepReport> seen = new ArrayList<>();
        StepReport.Sink sink = seen::add;
        StepReport.addSink(sink);
        Path db = ts.tempPath("load.lmdb");
        try {
            FeedToDb.run("load", feed(ts), db, ZipLoad.Options.DEFAULTS);
        } finally {
            StepReport.removeSink(sink);
        }
        Check.equals(1, seen.size(), "one report per stage");
        StepReport r = seen.get(0);
        Check.equals("load", r.tag(), "tagged with the stage");
        Check.equals(db, r.store(), "naming the store it wrote");
        Check.equals(2L, r.added().get("Line"), "added by class: " + r.added());
        Check.that(r.rewritten().isEmpty(), "a fresh store has nothing to rewrite: " + r.rewritten());
        Check.equals(2L, r.stored().get("Line"), "stored by class: " + r.stored());
        Check.isNull(r.serviceDays(), "a feed without a calendar names no day");
        Check.that(r.phases().containsKey("load"), "the load phase is timed: " + r.phases());
        Check.equals(0L, r.counts().get("bindEvents"), "the close-out counters ride along");
        Check.that(r.seconds() > 0 && r.maxHeapBytes() > 0, "wall time and heap ceiling");
    }

    @Test
    void testAFixReportsWhatItRewroteNotWhatItCopied(TestStore ts) throws Exception {
        Path db = ts.tempPath("fix.lmdb");
        FeedToDb.run("load", feed(ts), db, ZipLoad.Options.DEFAULTS);
        List<StepReport> seen = new ArrayList<>();
        StepReport.Sink sink = seen::add;
        StepReport.addSink(sink);
        try {
            InPlace.runInPlace((store, txn) -> { }, db, "noop", true);
        } finally {
            StepReport.removeSink(sink);
        }
        StepReport r = seen.get(0);
        Check.that(r.added().isEmpty() && r.rewritten().isEmpty(),
                "a fix that changed nothing wrote nothing: " + r.added() + " " + r.rewritten());
        Check.equals(2L, r.stored().get("Line"), "and the store still holds what it held");
        Check.that(r.phases().containsKey("apply") && r.phases().containsKey("resolve"),
                "both phases timed: " + r.phases());
    }

    @Test
    void testARowWrittenTwiceCountsOnce(TestStore ts) throws Exception {
        Path db = ts.tempPath("twice.lmdb");
        FeedToDb.run("load", feed(ts), db, ZipLoad.Options.DEFAULTS);
        List<StepReport> seen = new ArrayList<>();
        StepReport.Sink sink = seen::add;
        StepReport.addSink(sink);
        try {
            InPlace.runInPlace((store, txn) -> {
                for (int pass = 0; pass < 2; pass++) {
                    store.insertAnyObjects(txn, List.of(line("line:1"), line("line:3")));
                }
            }, db, "twice", true);
        } finally {
            StepReport.removeSink(sink);
        }
        StepReport r = seen.get(0);
        Check.equals(1L, r.rewritten().get("Line"), "line:1, held before, written twice: " + r.rewritten());
        Check.equals(1L, r.added().get("Line"), "line:3, new, written twice: " + r.added());
        Check.equals(3L, r.stored().get("Line"), "three lines stored");
    }

    private static noi.netex.model.Line line(String id) {
        noi.netex.model.Line l = new noi.netex.model.Line();
        l.setId(id);
        l.setVersion("1");
        return l;
    }

    @Test
    void testAFailingSinkDoesNotFailTheStage(TestStore ts) throws Exception {
        StepReport.Sink sink = r -> { throw new IllegalStateException("sink down"); };
        StepReport.addSink(sink);
        Path db = ts.tempPath("survives.lmdb");
        try {
            FeedToDb.run("survives", feed(ts), db, ZipLoad.Options.DEFAULTS);
        } finally {
            StepReport.removeSink(sink);
        }
        try (Store s = Stores.open(db, true); Txn tx = s.roTxn()) {
            Check.that(s.scanObjects(tx, noi.netex.model.Line.class).iterator().hasNext(),
                    "the store was built regardless");
        }
    }
}
