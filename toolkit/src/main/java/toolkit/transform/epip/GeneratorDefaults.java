package toolkit.transform.epip;

// The defaults every EPIP generator takes -- a codespace, a version, and which organisation a Line
// keeps primary -- as a record, so generator signatures read `f(Store db, Txn txn,
// GeneratorDefaults gd)`.

import noi.netex.model.Codespace;
import toolkit.model.NetexUtils;

/// What every EPIP generator is handed: the [Codespace] a generated id falls back to, the version
/// stamped on generated objects, and whether a Line carrying both an operatorRef and an
/// authorityRef keeps the Authority primary (see [EpipLines#epipLineGenerator]).
///
/// The codespace is a FALLBACK, not the prefix of every generated id. A generated object takes the
/// id grammar of the object it was generated from (see [NetexUtils#deriveId]); this is what a
/// generator uses when there is no source id, or when the source carries no class token to read.
///
/// It is also inserted into the store as a row, so the export declares it: an id carrying a
/// codespace the document never declares is what the profile forbids.
///
/// **The version is a STRING, not a number.** NeTEx types `@version` as a string, the beans type it
/// as {@link String}, and {@link EpipConfig#VERSION} is converted once here rather than at every
/// assignment.
public record GeneratorDefaults(Codespace codespace, String version, boolean authorityPrimary) {

    /// The test defaults: Codespace(id="cs", xmlns="test"), version "1", the Authority primary.
    public static final GeneratorDefaults TEST =
            new GeneratorDefaults(codespace("cs", "test", null), "1", true);

    /// The production defaults, from [EpipConfig]: the EPIP data codespace, the configured version
    /// as a string, and the Authority primary.
    public static final GeneratorDefaults PRODUCTION = new GeneratorDefaults(
            codespace(EpipConfig.CODESPACE_ID, EpipConfig.CODESPACE, EpipConfig.CODESPACE_URL),
            String.valueOf(EpipConfig.VERSION), true);

    /// The same defaults over a different codespace xmlns, for a publisher that does not want the
    /// EPIP one. The id follows the xmlns; the URL is left unset, because a publisher's codespace
    /// has no URL this can derive and NeTEx makes `XmlnsUrl` optional.
    ///
    /// The export has to be given the same xmlns — see `EpipDbToZip`'s `--codespace`. Every id
    /// neither side could read off a source object carries this prefix, and the two sides mint
    /// those ids independently.
    public static GeneratorDefaults withCodespace(String xmlns) {
        if (xmlns == null || xmlns.equals(EpipConfig.CODESPACE)) return PRODUCTION;
        return new GeneratorDefaults(codespace(xmlns, xmlns, null),
                String.valueOf(EpipConfig.VERSION), true);
    }

    /// The same defaults with `authorityPrimary` set: false keeps a Line's Operator primary and
    /// demotes its Authority into additionalOperators.
    public GeneratorDefaults withAuthorityPrimary(boolean authorityPrimary) {
        return new GeneratorDefaults(codespace, version, authorityPrimary);
    }

    private static Codespace codespace(String id, String xmlns, String url) {
        Codespace cs = new Codespace();
        cs.setId(id);
        cs.setXmlns(xmlns);
        cs.setXmlnsUrl(url);
        return cs;
    }
}
