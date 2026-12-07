package toolkit.codec;

// Regression test for the binding of a frequency group. JourneyFrequencyGroupGroup names
// FirstDayOffset and LastDayOffset in both its departure and its arrival branch; bound under one
// name, the base type fell back to an untyped list, and a HeadwayJourneyGroup's own elements,
// ScheduledHeadwayInterval and HeadwayDisplay, were dropped as unexpected, one bind event each.

import noi.netex.model.HeadwayJourneyGroup;
import noi.netex.model.TemplateServiceJourney;
import org.junit.jupiter.api.Test;
import toolkit.test.Check;
import toolkit.test.Gen;
import toolkit.test.TestStore;

import java.nio.charset.StandardCharsets;

public class TestHeadwayJourneyGroup {

    /// As the Swiss export writes a cableway's template journey, reduced to its frequency group.
    private static final String DEPARTURES = """
        <TemplateServiceJourney xmlns="http://www.netex.org.uk/netex" id="ch:1:ServiceJourney:j7000" version="any">\
        <frequencyGroups>\
        <HeadwayJourneyGroup id="ch:1:HeadwayJourneyGroup:1158" version="any">\
        <Name>1158</Name>\
        <FirstDepartureTime>08:30:00</FirstDepartureTime>\
        <FirstDayOffset>0</FirstDayOffset>\
        <LastDepartureTime>16:30:00</LastDepartureTime>\
        <LastDayOffset>1</LastDayOffset>\
        <ScheduledHeadwayInterval>PT1M</ScheduledHeadwayInterval>\
        <HeadwayDisplay>DisplayPassingTimesOnly</HeadwayDisplay>\
        </HeadwayJourneyGroup>\
        </frequencyGroups>\
        </TemplateServiceJourney>""";

    /// The arrival branch, whose day offsets carry the same element names.
    private static final String ARRIVALS = DEPARTURES
            .replace("FirstDepartureTime", "FirstArrivalTime")
            .replace("LastDepartureTime", "LastArrivalTime");

    private static String roundTrip(String xml) {
        FragmentCodec codec = new FragmentCodec();
        BindEvents.reset();
        Object o = codec.decode(codec.encodeRaw(xml.getBytes(StandardCharsets.UTF_8)),
                TemplateServiceJourney.class);
        Check.equals(0L, BindEvents.total(), "every element binds");
        return new String(codec.marshalFragment(o), StandardCharsets.UTF_8);
    }

    @Test
    void testTheHeadwayIntervalAndDisplayBind() {
        String out = roundTrip(DEPARTURES);
        Check.that(out.contains("<ScheduledHeadwayInterval>PT1M</ScheduledHeadwayInterval>"),
                "the interval survives: " + out);
        Check.that(out.contains("<HeadwayDisplay>DisplayPassingTimesOnly</HeadwayDisplay>"),
                "the display survives: " + out);
    }

    @Test
    void testEachBranchKeepsItsDayOffsetsInPlace() {
        for (String xml : new String[] {DEPARTURES, ARRIVALS}) {
            String out = roundTrip(xml);
            String first = xml.contains("FirstArrivalTime") ? "FirstArrivalTime" : "FirstDepartureTime";
            String last = first.replace("First", "Last");
            Check.that(out.contains("<" + first + ">08:30:00</" + first + "><FirstDayOffset>0</FirstDayOffset>"
                            + "<" + last + ">16:30:00</" + last + "><LastDayOffset>1</LastDayOffset>"),
                    "each offset follows its own time, in schema order: " + out);
        }
    }

    /// The load binds the source first: the store's row must hold the interval as published.
    @Test
    void testTheLoadKeepsTheHeadway(TestStore db) throws Exception {
        String journey = DEPARTURES.replace(" xmlns=\"http://www.netex.org.uk/netex\"", "");
        BindEvents.reset();
        db.loadNetex("<TimetableFrame id=\"tf\" version=\"1\"><vehicleJourneys>" + journey
                + "</vehicleJourneys></TimetableFrame>");
        Check.equals(0L, BindEvents.total(), "the load binds every element");
        TemplateServiceJourney tsj = Gen.byId(db, TemplateServiceJourney.class).get("ch:1:ServiceJourney:j7000");
        HeadwayJourneyGroup g = (HeadwayJourneyGroup) tsj.getFrequencyGroups()
                .getHeadwayJourneyGroupRefOrHeadwayJourneyGroupOrRhythmicalJourneyGroupRef().get(0);
        Check.equals("PT1M", g.getScheduledHeadwayInterval().toXmlFormat(), "the stored interval");
    }
}
