package toolkit.harness;

// Each stage the harness runs counts under a noi.netex.diag.Tally of its own, so two stages run one
// after the other in one JVM are reported and judged on their own counts -- the three counters
// Harness.finish gates on, and what the stage's worker threads count.

import jakarta.xml.bind.ValidationEvent;
import jakarta.xml.bind.helpers.ValidationEventImpl;
import noi.netex.model.Line;
import noi.netex.model.VersionOfObjectRefStructure;
import noi.netex.time.UnparsedTally;
import noi.netex.time.XmlTime;
import org.junit.jupiter.api.Test;
import noi.netex.time.TestUnparsedTime;
import toolkit.codec.BindEvents;
import toolkit.load.ZipLoad;
import toolkit.prov.LoadReport;
import toolkit.store.AbstractLmdbStore;
import toolkit.store.Txn;
import toolkit.test.Check;
import toolkit.test.TestStore;
import toolkit.util.Workers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;

public class TestStageTally {

    private static void bindEvent() {
        BindEvents.unmarshalling(e -> true)
                .handleEvent(new ValidationEventImpl(ValidationEvent.ERROR, "unparseable", null));
    }

    @Test
    void testASecondStageIsNotJudgedOnTheFirstStagesBindEvents() throws Exception {
        long[] seen = new long[2];
        Harness.stage("one", () -> {
            bindEvent();
            seen[0] = BindEvents.total();
        });
        Harness.stage("two", () -> seen[1] = BindEvents.total());
        Check.equals(1L, seen[0], "the first stage counts its own event");
        Check.equals(0L, seen[1], "and the second, which raised none, reports none");
    }

    @Test
    void testAWorkerCountsToTheStageThatStartedIt() throws Exception {
        long jvmBefore = BindEvents.total();
        long[] seen = new long[1];
        Harness.stage("pooled", () -> {
            ExecutorService pool = Workers.pool("test-stage", 2);
            try {
                pool.submit(TestStageTally::bindEvent).get();
            } finally {
                pool.shutdownNow();
            }
            Workers.runAll("test-stage-all", List.of(TestStageTally::bindEvent));
            seen[0] = BindEvents.total();
        });
        Check.equals(2L, seen[0], "both workers' events are the stage's");
        Check.equals(jvmBefore, BindEvents.total(), "and none of them landed outside it");
    }

    @Test
    void testUnparsedTimesAreCountedPerStage() throws Exception {
        long[] seen = new long[2];
        Harness.stage("one", () -> {
            XmlTime.parse("25:99:xx");
            seen[0] = UnparsedTally.total();
        });
        Harness.stage("two", () -> seen[1] = UnparsedTally.total());
        Check.equals(1L, seen[0], "the first stage counts its unparsed carrier");
        Check.equals(0L, seen[1], "the second counts none");
    }

    @Test
    void testRefFallbacksAreCountedPerStage(TestStore ts) throws Exception {
        try (Txn txn = ts.store.rwTxn()) {
            Line l = new Line();
            l.setId("X:1");
            l.setVersion("1");
            ts.store.insertAnyObjects(txn, List.of(l));
            txn.commit();
        }
        VersionOfObjectRefStructure classless = new VersionOfObjectRefStructure();
        classless.setRef("X:1");
        long[] seen = new long[2];
        Harness.stage("one", () -> {
            try (Txn tx = ts.store.roTxn()) {
                ts.store.loadObjectByReference(tx, classless);
            }
            seen[0] = AbstractLmdbStore.refFallbacks();
        });
        Harness.stage("two", () -> seen[1] = AbstractLmdbStore.refFallbacks());
        Check.equals(1L, seen[0], "the first stage counts its fallback scan");
        Check.equals(0L, seen[1], "the second counts none");
    }

    /// Two loads in one JVM through the non-exiting entry point: the second, clean feed's report
    /// carries none of the first feed's unparsed times.
    @Test
    void testTwoLoadsInOneJvmReportTheirOwnCounts(TestStore ts) throws Exception {
        Path junk = ts.tempPath("junk.xml");
        Files.writeString(junk, TestStore.SKELETON.replace("__FRAMES__", TestUnparsedTime.JUNK));
        Path clean = ts.tempPath("clean.xml");
        Files.writeString(clean, TestStore.SKELETON.replace("__FRAMES__",
                "<ServiceFrame id=\"sf\" version=\"1\"><lines>"
                + "<Line id=\"line:1\" version=\"1\"><Name>L</Name></Line>"
                + "</lines></ServiceFrame>"));
        Path a = ts.tempPath("junk.lmdb");
        Path b = ts.tempPath("clean.lmdb");
        FeedToDb.run("junk", junk, a, ZipLoad.Options.DEFAULTS);
        FeedToDb.run("clean", clean, b, ZipLoad.Options.DEFAULTS);
        Check.that(LoadReport.read(a).get("unparsedTime") > 0,
                "the junk feed's report counts its unparsed times: " + LoadReport.read(a));
        Check.equals(0L, LoadReport.read(b).getOrDefault("unparsedTime", 0L),
                "and the clean feed's, loaded after it in the same JVM, counts none");
    }
}
