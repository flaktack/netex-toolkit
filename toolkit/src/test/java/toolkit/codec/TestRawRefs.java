package toolkit.codec;

// toolkit.codec.RawRefs: the reference attributes of a fragment, read off its bytes, must be the
// values the bound object holds -- or a superset, never fewer.

import org.junit.jupiter.api.Test;
import toolkit.test.Check;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class TestRawRefs {

    private static List<String> refs(String xml) {
        List<String> out = new ArrayList<>();
        RawRefs.forEach(xml.getBytes(StandardCharsets.UTF_8), (element, attribute, value) -> {
            out.add(element + "@" + attribute + "=" + value);
            return true;
        });
        return out;
    }

    @Test
    void testEveryReferenceAttributeWithItsElement() {
        Check.equals(List.of(
                        "ServiceJourney@responsibilitySetRef=at:vvv:ResponsibilitySet:VA_LIEm:",
                        "LineRef@ref=ch:2:Line:81_VVV.B.201",
                        "ServiceJourneyPatternRef@ref=P1"),
                refs("""
                        <ServiceJourney id="sj" version="1" responsibilitySetRef="at:vvv:ResponsibilitySet:VA_LIEm:">
                          <Name>ref="not a reference"</Name>
                          <LineRef ref="ch:2:Line:81_VVV.B.201" version="any"/>
                          <ServiceJourneyPatternRef version="1" ref="P1"/>
                        </ServiceJourney>"""),
                "ref and *Ref attributes, not text that looks like one, not id or version");
    }

    @Test
    void testValuesReadAsTheBindingReadsThem() {
        Check.equals(List.of("OperatorRef@ref=a&b", "LineRef@ref=L 1", "TypeOfProductCategoryRef@ref=é"),
                refs("<SJ><OperatorRef ref = 'a&amp;b'/><LineRef ref=\" L 1 \"/>"
                        + "<n:TypeOfProductCategoryRef n:ref=\"&#xE9;\"/></SJ>"),
                "single quotes, spaces round '=', entities, surrounding whitespace, a namespace prefix");
    }

    @Test
    void testNamesAny() {
        byte[] xml = "<SJ><LineRef ref=\"L1\"/><OperatorRef ref=\"O2\"/></SJ>"
                .getBytes(StandardCharsets.UTF_8);
        Check.that(RawRefs.namesAny(xml, Set.of("O2", "X")), "names O2");
        Check.that(!RawRefs.namesAny(xml, Set.of("SJ", "L", "O")), "and nothing it does not name");
    }

    @Test
    void testRootChildTextReadsTheRootsOwnChildOnly() {
        byte[] xml = ("<ServiceJourney id=\"sj\"><!-- <TransportMode>bus</TransportMode> -->"
                + "<calls><Call><TransportMode>bus</TransportMode></Call></calls>"
                + "<n:TransportMode> rail </n:TransportMode><Name a=\"x>y\">N</Name></ServiceJourney>")
                .getBytes(StandardCharsets.UTF_8);
        Check.equals(List.of("rail"), RawRefs.rootChildText(xml, "TransportMode"),
                "the journey's own mode, not a call's, not a comment's");
        Check.equals(List.of("N"), RawRefs.rootChildText(xml, "Name"),
                "past an attribute value holding '>'");
        Check.equals(List.of(), RawRefs.rootChildText(xml, "PrivateCode"), "an absent child");
        Check.equals(java.util.Collections.singletonList(null), RawRefs.rootChildText(
                "<SJ><TransportMode><x/></TransportMode></SJ>".getBytes(StandardCharsets.UTF_8),
                "TransportMode"), "a child with element content reads as null");
    }
}
