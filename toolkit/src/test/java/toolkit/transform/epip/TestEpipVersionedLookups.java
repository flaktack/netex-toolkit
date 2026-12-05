package toolkit.transform.epip;

// Two EPIP generators that look an object up across versions, and must not let the store's
// iteration order decide what they find.
//
// A feed may publish one Line in several versions, each naming its own operator; a journey's
// operator is backfilled from the version its lineRef names. The shared Direction a pattern's
// direction type is turned into is one object per type, so its version is the generator's, whatever
// the version of the pattern that first needed it.

import noi.netex.model.ServiceJourneyPattern;
import org.junit.jupiter.api.Test;
import toolkit.harness.EpipToDb;
import toolkit.store.Store;
import toolkit.store.Stores;
import toolkit.store.Txn;
import toolkit.test.Check;
import toolkit.test.TestStore;

import java.nio.file.Path;

public class TestEpipVersionedLookups {

    /// lineV in versions 1, 2 and 10, each with its own operator. sjV1 and sjV2 name a version;
    /// sjPat reaches the line through its pattern's routeView.
    /// pat7 and pat9 share a direction type at different versions.
    private static final String NETEX = """
        <ServiceFrame id="sf" version="1">
          <lines>
            <Line id="lineV" version="1"><Name>V</Name><OperatorRef ref="op1" version="any"/></Line>
            <Line id="lineV" version="2"><Name>V</Name><OperatorRef ref="op2" version="any"/></Line>
            <Line id="lineV" version="10"><Name>V</Name><OperatorRef ref="op10" version="any"/></Line>
          </lines>
          <scheduledStopPoints>
            <ScheduledStopPoint id="sspA" version="1"><Name>Alpha</Name></ScheduledStopPoint>
            <ScheduledStopPoint id="sspB" version="1"><Name>Beta</Name></ScheduledStopPoint>
          </scheduledStopPoints>
          <journeyPatterns>
            <ServiceJourneyPattern id="pat7" version="7">
              <RouteView><LineRef ref="lineV" version="1"/></RouteView>
              <DirectionType>outbound</DirectionType>
              <pointsInSequence>
                <StopPointInJourneyPattern id="p71" version="7" order="1"><ScheduledStopPointRef ref="sspA" version="1"/></StopPointInJourneyPattern>
                <StopPointInJourneyPattern id="p72" version="7" order="2"><ScheduledStopPointRef ref="sspB" version="1"/></StopPointInJourneyPattern>
              </pointsInSequence>
            </ServiceJourneyPattern>
            <ServiceJourneyPattern id="pat9" version="9">
              <DirectionType>outbound</DirectionType>
              <pointsInSequence>
                <StopPointInJourneyPattern id="p91" version="9" order="1"><ScheduledStopPointRef ref="sspA" version="1"/></StopPointInJourneyPattern>
                <StopPointInJourneyPattern id="p92" version="9" order="2"><ScheduledStopPointRef ref="sspB" version="1"/></StopPointInJourneyPattern>
              </pointsInSequence>
            </ServiceJourneyPattern>
          </journeyPatterns>
        </ServiceFrame>
        <TimetableFrame id="tf" version="1">
          <vehicleJourneys>
            <ServiceJourney id="sjV1" version="1">
              <ServiceJourneyPatternRef ref="pat9" version="9"/>
              <LineRef ref="lineV" version="1"/>
            </ServiceJourney>
            <ServiceJourney id="sjV2" version="1">
              <ServiceJourneyPatternRef ref="pat9" version="9"/>
              <LineRef ref="lineV" version="2"/>
            </ServiceJourney>
            <ServiceJourney id="sjPat" version="1">
              <ServiceJourneyPatternRef ref="pat7" version="7"/>
            </ServiceJourney>
          </vehicleJourneys>
        </TimetableFrame>
        """;

    @Test
    void testTheSharedDirectionTakesTheGeneratorsVersion(TestStore ts) throws Exception {
        Path file = ts.buildDbFile(NETEX, "versioned-direction.lmdb");
        EpipToDb.inPlace(file, GeneratorDefaults.TEST);
        try (Store db = Stores.open(file, true); Txn txn = db.roTxn()) {
            int directions = 0;
            for (Object o : db.iterOnlyObjects(txn, noi.netex.model.Direction.class)) {
                noi.netex.model.Direction d = (noi.netex.model.Direction) o;
                Check.equals(GeneratorDefaults.TEST.version(), d.getVersion(),
                        d.getId() + " carries the generator's version");
                directions++;
            }
            Check.equals(1, directions, "one Direction for the one direction type");
            for (Object o : db.iterOnlyObjects(txn, ServiceJourneyPattern.class)) {
                ServiceJourneyPattern sjp = (ServiceJourneyPattern) o;
                Check.equals(GeneratorDefaults.TEST.version(), sjp.getDirectionRef().getVersion(),
                        sjp.getId() + " refers to that version");
            }
        }
    }
}
