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

    /// The text of every direct child of the root element whose local name is `name`, in order;
    /// a child holding elements of its own, or one this cannot read plainly, contributes null.
    /// Empty when the root has no such child. Entities are replaced and the text stripped, as a
    /// bound token field would hold it.
    public static java.util.List<String> rootChildText(byte[] fragment, String name) {
        java.util.List<String> out = new java.util.ArrayList<>();
        int n = fragment.length;
        int depth = 0;
        int i = 0;
        while (i < n) {
            if (fragment[i] != '<') {
                i++;
                continue;
            }
            if (startsWith(fragment, i, "<!--")) {
                i = indexOf(fragment, i + 4, "-->") + 3;
                continue;
            }
            if (startsWith(fragment, i, "<![CDATA[")) {
                i = indexOf(fragment, i + 9, "]]>") + 3;
                continue;
            }
            if (i + 1 < n && (fragment[i + 1] == '?' || fragment[i + 1] == '!')) {
                i = indexOf(fragment, i + 2, ">") + 1;
                continue;
            }
            boolean end = i + 1 < n && fragment[i + 1] == '/';
            int s = end ? i + 2 : i + 1;
            int e = s;
            while (e < n && isNameChar(fragment[e])) e++;
            int close = tagEnd(fragment, e);
            if (close < 0) return out;
            boolean selfClosing = fragment[close - 1] == '/';
            if (end) {
                depth--;
            } else {
                if (depth == 1 && localName(fragment, s, e).equals(name)) {
                    out.add(selfClosing ? "" : text(fragment, close + 1));
                }
                if (!selfClosing) depth++;
            }
            i = close + 1;
        }
        return out;
    }

    /// The text from `from` to the next '<' if that is the element's own end tag, else null.
    private static String text(byte[] b, int from) {
        int lt = indexOf(b, from, "<");
        if (lt >= b.length || lt + 1 >= b.length || b[lt + 1] != '/') return null;
        return unescape(new String(b, from, lt - from, StandardCharsets.UTF_8)).strip();
    }

    /// The '>' closing the tag whose name ends at `from`, past any quoted attribute value.
    private static int tagEnd(byte[] b, int from) {
        byte quote = 0;
        for (int k = from; k < b.length; k++) {
            byte c = b[k];
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return k;
            }
        }
        return -1;
    }

    private static boolean startsWith(byte[] b, int at, String s) {
        if (at + s.length() > b.length) return false;
        for (int k = 0; k < s.length(); k++) if (b[at + k] != s.charAt(k)) return false;
        return true;
    }

    /// The index of `s` at or after `from`, or the array's length when it does not occur.
    private static int indexOf(byte[] b, int from, String s) {
        for (int k = Math.max(0, from); k + s.length() <= b.length; k++) {
            if (startsWith(b, k, s)) return k;
        }
        return b.length;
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
