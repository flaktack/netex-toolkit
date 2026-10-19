package toolkit.codec;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/// The references a stored fragment makes, read off its bytes without binding it.
///
/// A pass that only asks which ids an object names -- its Line, its operator, its pattern -- pays
/// for a full JAXB decode of every row to read three attributes. This reads the attributes that
/// carry a reference instead: `ref`, and any attribute whose name ends in `Ref`, such as
/// `responsibilitySetRef`. Each value comes back as the bound field would hold it, entities
/// replaced and surrounding whitespace dropped, with the name of the element it sits on.
///
/// The scan is lexical. It does not check the fragment is well-formed and does not know the
/// schema, so a caller uses it to narrow a population, then decodes what is left to decide: an
/// object that names an id has that id among these values, and the values may hold a little more
/// than the schema would call a reference.
public final class RawRefs {

    private RawRefs() {}

    /// What [#forEach] hands each reference to.
    @FunctionalInterface
    public interface Visitor {
        /// `element` is the local name of the element the attribute sits on; returning false
        /// stops the scan.
        boolean visit(String element, String attribute, String value);
    }

    /// Whether `fragment` names any of `ids` in a reference attribute.
    public static boolean namesAny(byte[] fragment, Set<String> ids) {
        boolean[] found = {false};
        forEach(fragment, (element, attribute, value) -> {
            if (ids.contains(value)) found[0] = true;
            return !found[0];
        });
        return found[0];
    }

    /// Every reference attribute in `fragment`, in document order.
    public static void forEach(byte[] fragment, Visitor visitor) {
        int n = fragment.length;
        int i = 0;
        String element = null;
        while (i < n) {
            byte b = fragment[i];
            if (b == '<') {
                // A start tag: its name is what the attributes until the next '>' sit on. An end
                // tag, a comment or a processing instruction names no element here.
                int s = i + 1;
                if (s < n && isNameStart(fragment[s])) {
                    int e = s;
                    while (e < n && isNameChar(fragment[e])) e++;
                    element = localName(fragment, s, e);
                    i = e;
                } else {
                    element = null;
                    i = s;
                }
                continue;
            }
            if (b == '>') {
                element = null;
                i++;
                continue;
            }
            if (b != '=' || element == null) {
                i++;
                continue;
            }
            // An attribute: its name ends where the whitespace before '=' begins.
            int e = i;
            while (e > 0 && isSpace(fragment[e - 1])) e--;
            int s = e;
            while (s > 0 && isNameChar(fragment[s - 1])) s--;
            int q = i + 1;
            while (q < n && isSpace(fragment[q])) q++;
            if (q >= n || (fragment[q] != '"' && fragment[q] != '\'')) {
                i++;
                continue;
            }
            byte quote = fragment[q];
            int vs = q + 1;
            int ve = vs;
            while (ve < n && fragment[ve] != quote) ve++;
            if (isReference(fragment, s, e)) {
                String attribute = localName(fragment, s, e);
                String value = unescape(new String(fragment, vs, ve - vs, StandardCharsets.UTF_8))
                        .strip();
                if (!visitor.visit(element, attribute, value)) return;
            }
            i = ve + 1;
        }
    }

    /// `ref`, or a name ending in `Ref`, after any namespace prefix.
    private static boolean isReference(byte[] b, int s, int e) {
        int from = s;
        for (int k = s; k < e; k++) if (b[k] == ':') from = k + 1;
        int len = e - from;
        if (len == 3 && b[from] == 'r' && b[from + 1] == 'e' && b[from + 2] == 'f') return true;
        return len > 3 && b[e - 3] == 'R' && b[e - 2] == 'e' && b[e - 1] == 'f';
    }

    private static String localName(byte[] b, int s, int e) {
        int from = s;
        for (int k = s; k < e; k++) if (b[k] == ':') from = k + 1;
        return new String(b, from, e - from, StandardCharsets.US_ASCII);
    }

    private static String unescape(String v) {
        if (v.indexOf('&') < 0) return v;
        StringBuilder out = new StringBuilder(v.length());
        for (int k = 0; k < v.length(); k++) {
            char c = v.charAt(k);
            int semi = c == '&' ? v.indexOf(';', k) : -1;
            if (semi < 0) {
                out.append(c);
                continue;
            }
            String entity = v.substring(k + 1, semi);
            switch (entity) {
                case "amp" -> out.append('&');
                case "lt" -> out.append('<');
                case "gt" -> out.append('>');
                case "quot" -> out.append('"');
                case "apos" -> out.append('\'');
                default -> {
                    int cp = codePoint(entity);
                    if (cp >= 0) out.appendCodePoint(cp);
                    else out.append(v, k, semi + 1);
                }
            }
            k = semi;
        }
        return out.toString();
    }

    /// A character reference's code point, or -1 for anything else, malformed ones included.
    private static int codePoint(String entity) {
        try {
            if (entity.startsWith("#x")) return Integer.parseInt(entity.substring(2), 16);
            if (entity.startsWith("#")) return Integer.parseInt(entity.substring(1));
        } catch (NumberFormatException ignored) {
            // left as written
        }
        return -1;
    }

    private static boolean isSpace(byte b) {
        return b == ' ' || b == '\t' || b == '\n' || b == '\r';
    }

    private static boolean isNameStart(byte b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || b == '_' || b < 0;
    }

    private static boolean isNameChar(byte b) {
        return isNameStart(b) || (b >= '0' && b <= '9') || b == '-' || b == '.' || b == ':';
    }
}
