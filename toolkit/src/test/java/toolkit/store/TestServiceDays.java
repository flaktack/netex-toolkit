package toolkit.store;

import org.junit.jupiter.api.Test;
import toolkit.harness.FeedToDb;
import toolkit.load.ZipLoad;
import toolkit.test.Check;
import toolkit.test.TestStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

public class TestServiceDays {

    @Test
    void testTheSpanCoversPeriodsAndAssignedDates(TestStore ts) throws Exception {
        Path xml = ts.tempPath("cal.xml");
        Files.writeString(xml, TestStore.SKELETON.replace("__FRAMES__",
                "<ServiceCalendarFrame id=\"scf\" version=\"1\">"
                + "<operatingPeriods>"
                + "<UicOperatingPeriod id=\"op:1\" version=\"1\">"
                + "<FromDate>2026-12-14T00:00:00</FromDate><ToDate>2027-03-31T00:00:00</ToDate>"
                + "<ValidDayBits>1</ValidDayBits></UicOperatingPeriod>"
                + "</operatingPeriods>"
                + "<dayTypeAssignments>"
                + "<DayTypeAssignment id=\"dta:1\" version=\"1\" order=\"1\">"
                + "<Date>2027-06-02</Date><DayTypeRef ref=\"dt:1\" version=\"1\"/></DayTypeAssignment>"
                + "</dayTypeAssignments>"
                + "</ServiceCalendarFrame>"));
        Path db = ts.tempPath("cal.lmdb");
        FeedToDb.run("cal", xml, db, ZipLoad.Options.DEFAULTS);
        try (Store s = Stores.open(db, true); Txn tx = s.roTxn()) {
            Check.equals(new ServiceDays(LocalDate.of(2026, 12, 14), LocalDate.of(2027, 6, 2)),
                    ServiceDays.of(s, tx), "from the period's start to the assigned date");
        }
    }

    @Test
    void testAnAvailabilityConditionNamesItsDays(TestStore ts) throws Exception {
        Path xml = ts.tempPath("ac.xml");
        Files.writeString(xml, TestStore.SKELETON.replace("__FRAMES__",
                "<ServiceCalendarFrame id=\"scf\" version=\"1\"><contentValidityConditions>"
                + "<AvailabilityCondition id=\"ac:1\" version=\"1\">"
                + "<FromDate>2026-12-13T00:00:00</FromDate><ToDate>2027-12-11T00:00:00</ToDate>"
                + "<ValidDayBits>0110</ValidDayBits></AvailabilityCondition>"
                + "</contentValidityConditions></ServiceCalendarFrame>"));
        Path db = ts.tempPath("ac.lmdb");
        FeedToDb.run("ac", xml, db, ZipLoad.Options.DEFAULTS);
        try (Store s = Stores.open(db, true); Txn tx = s.roTxn()) {
            Check.equals(new ServiceDays(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15)),
                    ServiceDays.of(s, tx), "the condition's set bits, not its bounds");
        }
    }

    @Test
    void testAStoreWithoutACalendarHasNoSpan(TestStore ts) throws Exception {
        Path xml = ts.tempPath("lines.xml");
        Files.writeString(xml, TestStore.SKELETON.replace("__FRAMES__",
                "<ServiceFrame id=\"sf\" version=\"1\"><lines>"
                + "<Line id=\"line:1\" version=\"1\"><Name>L</Name></Line>"
                + "</lines></ServiceFrame>"));
        Path db = ts.tempPath("lines.lmdb");
        FeedToDb.run("lines", xml, db, ZipLoad.Options.DEFAULTS);
        try (Store s = Stores.open(db, true); Txn tx = s.roTxn()) {
            Check.isNull(ServiceDays.of(s, tx), "no calendar class, no span");
        }
    }

    @Test
    void testAPeriodsBitsNameItsDaysAndOverrideItsBounds() {
        LocalDate[] span = new LocalDate[2];
        ServiceDays.scan("<UicOperatingPeriod><FromDate>2023-02-02T00:00:00</FromDate>"
                + "<ToDate>2099-12-31T00:00:00</ToDate><ValidDayBits>0011100</ValidDayBits>"
                + "</UicOperatingPeriod>", span);
        Check.equals(LocalDate.of(2023, 2, 4), span[0], "the first set bit");
        Check.equals(LocalDate.of(2023, 2, 6), span[1], "the last set bit, the 2099 bound unread");
        LocalDate[] none = new LocalDate[2];
        ServiceDays.scan("<UicOperatingPeriod><FromDate>1970-01-01</FromDate><ToDate>1970-01-01"
                + "</ToDate><ValidDayBits>0</ValidDayBits></UicOperatingPeriod>", none);
        Check.isNull(none[0], "a period with no day set names none");
    }

    @Test
    void testAPrefixedTagAndAnUnparsableValueAreHandled() {
        LocalDate[] span = new LocalDate[2];
        ServiceDays.scan("<n:ServiceCalendar><n:FromDate>2026-01-05</n:FromDate>"
                + "<ToDate>2026-12-12T23:59:59</ToDate><Date>someday</Date>"
                + "<DateOther>1999-01-01</DateOther></n:ServiceCalendar>", span);
        Check.equals(LocalDate.of(2026, 1, 5), span[0], "a prefixed FromDate is read");
        Check.equals(LocalDate.of(2026, 12, 12), span[1], "a dateTime yields its date");
    }
}
