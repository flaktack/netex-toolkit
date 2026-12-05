package toolkit.store;

import toolkit.codec.FragmentCodec;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;

/// The first and last day a store's timetable runs on, read off the stored fragments without
/// decoding them.
///
/// A `UicOperatingPeriod` or an `AvailabilityCondition` contributes its first and last day whose
/// `ValidDayBits` bit is set: feeds declare open-ended periods (to 2099, from 1970) whose bits name
/// the days that run. The Swiss export keeps its whole calendar in conditions. A period without
/// bits, an `OperatingPeriod` or a `ServiceCalendar`, contributes its `FromDate` and
/// `ToDate`; a `DayTypeAssignment` its `Date`; an `OperatingDay` its `CalendarDate`. Embedded
/// elements count as first-class ones do. A frame's `ValidBetween` is not read.
///
/// @param first the earliest day
/// @param last  the latest day
public record ServiceDays(LocalDate first, LocalDate last) {

    static final Set<String> CLASSES = Set.of(
            "ServiceCalendar", "UicOperatingPeriod", "OperatingPeriod", "DayTypeAssignment",
            "OperatingDay", "AvailabilityCondition");

    /// The span of `store`'s calendar classes, or null when none of them holds a day.
    public static ServiceDays of(Store store, Txn txn) {
        FragmentCodec codec = new FragmentCodec();
        LocalDate[] span = new LocalDate[2];
        for (String name : CLASSES) {
            Class<?> c = store.classForName(name);
            if (c == null) continue;
            for (RawRow r : store.iterRawObjects(txn, c)) {
                scan(new String(codec.decompress(r.blob()), StandardCharsets.UTF_8), span);
            }
        }
        return span[0] == null ? null : new ServiceDays(span[0], span[1]);
    }

    /// Widen `span` by the days of one fragment. A start tag may carry a namespace prefix; a date
    /// may be a dateTime, of which the date is taken. A period's bounds are held until its next
    /// sibling shows whether bits follow them.
    static void scan(String xml, LocalDate[] span) {
        LocalDate from = null, to = null;
        for (int i = xml.indexOf('<'); i >= 0; i = xml.indexOf('<', i + 1)) {
            int end = i + 1;
            while (end < xml.length() && isNameChar(xml.charAt(end))) end++;
            if (end >= xml.length() || xml.charAt(end) != '>') continue;
            String name = xml.substring(i + 1, end);
            name = name.substring(name.lastIndexOf(':') + 1);
            int close = xml.indexOf('<', end);
            if (close < 0) break;
            String text = xml.substring(end + 1, close).trim();
            switch (name) {
                case "FromDate" -> {
                    widen(span, from);
                    widen(span, to);
                    from = date(text);
                    to = null;
                }
                case "ToDate" -> to = date(text);
                case "ValidDayBits" -> {
                    if (from == null) break;
                    int a = text.indexOf('1');
                    if (a >= 0) {
                        widen(span, from.plusDays(a));
                        widen(span, from.plusDays(text.lastIndexOf('1')));
                    }
                    from = to = null;
                }
                case "Date", "CalendarDate" -> widen(span, date(text));
                default -> { }
            }
        }
        widen(span, from);
        widen(span, to);
    }

    private static LocalDate date(String text) {
        if (text.length() < 10) return null;
        try {
            return LocalDate.parse(text.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static void widen(LocalDate[] span, LocalDate d) {
        if (d == null) return;
        if (span[0] == null || d.isBefore(span[0])) span[0] = d;
        if (span[1] == null || d.isAfter(span[1])) span[1] = d;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == ':' || c == '_' || c == '-' || c == '.';
    }
}
