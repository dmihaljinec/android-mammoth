package org.zwobble.mammoth.tests;

import org.junit.jupiter.api.Test;
import org.zwobble.mammoth.ConversionLimits;
import org.zwobble.mammoth.ConversionLimits.ExceededException;
import org.zwobble.mammoth.ConversionLimits.Limit;
import org.zwobble.mammoth.internal.docx.ContentTypes;
import org.zwobble.mammoth.internal.docx.Relationship;
import org.zwobble.mammoth.internal.docx.Relationships;
import org.zwobble.mammoth.internal.documents.Style;
import org.zwobble.mammoth.internal.html.Html;
import org.zwobble.mammoth.internal.html.HtmlNode;
import org.zwobble.mammoth.internal.xml.NamespacePrefixes;
import org.zwobble.mammoth.internal.xml.parsing.XmlParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zwobble.mammoth.internal.util.Lists.list;
import static org.zwobble.mammoth.internal.util.Maps.map;

/**
 * Added by Proton AG: what a conversion reads and writes is counted against {@link ConversionLimits}.
 * An element counts 64 units plus the length of its local name; an attribute, a namespace
 * declaration or a piece of text 16 units plus its characters; the limit is 64 units per element
 * allowed.
 */
public class ConversionLimitsTests {
    private static final String BOM = "\uFEFF";
    private static final long NO_LIMIT = 1_000_000;

    private final XmlParser parser = new XmlParser(NamespacePrefixes.builder().build());

    @Test
    public void elementsWithTheCharactersOfTheirNamesAtTheLimitPassAndOneMoreIsTooMany() throws IOException {
        // 64 elements of one-character names: 64 x 65 units, the units of 65 elements.
        withinElements(65, () -> parse(elements(64)));

        assertExceeded(Limit.ELEMENTS, () -> withinElements(65, () -> parse(elements(65))));
    }

    @Test
    public void anAttributeCountsAsAQuarterOfAnElementWithItsCharacters() throws IOException {
        // 65 for the element, 16 + 1 + 46 for the attribute: the units of 2 elements.
        withinElements(2, () -> parse("<a w=\"" + repeat("x", 46) + "\"/>"));

        assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> parse("<a w=\"" + repeat("x", 47) + "\"/>")));
    }

    @Test
    public void aNamespaceDeclarationCountsAsAQuarterOfAnElementWithItsCharacters() throws IOException {
        withinElements(2, () -> parse("<a xmlns:p=\"" + repeat("u", 46) + "\"/>"));

        assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> parse("<a xmlns:p=\"" + repeat("u", 47) + "\"/>")));
    }

    @Test
    public void aPieceOfTextCountsAsAQuarterOfAnElementWithItsCharacters() throws IOException {
        withinElements(2, () -> parse("<a>" + repeat("x", 47) + "</a>"));

        assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> parse("<a>" + repeat("x", 48) + "</a>")));
    }

    @Test
    public void eachPieceOfTextTheParserReportsCounts() throws IOException {
        // The JDK's parser reports the text around each reference, comment, processing instruction
        // and CDATA section apart, as Android's also does for each line feed: 17 units each here.
        for (String piece : list("&amp;", "&#65;", "x<!---->", "x<?p?>", "<![CDATA[x]]>")) {
            withinElements(2, () -> parse("<a>" + repeat(piece, 3) + "</a>"));

            assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> parse("<a>" + repeat(piece, 4) + "</a>")), piece);
        }
    }

    @Test
    public void elementsAreCountedInAnyEncoding() throws IOException {
        // In UTF-16, the first byte of these names reads as `/` (2F) or `!` (21) once zero bytes are skipped.
        assertElementsCounted(StandardCharsets.UTF_16LE, "\u4E2F");
        assertElementsCounted(StandardCharsets.UTF_16LE, "\u012F");
        assertElementsCounted(StandardCharsets.UTF_16BE, "\u2126");
    }

    private void assertElementsCounted(Charset charset, String name) throws IOException {
        String declaration = "<?xml version=\"1.0\" encoding=\"" + charset.name() + "\"?>";
        byte[] bytes = (BOM + declaration + "<a>" + repeat("<" + name + "/>", 10) + "</a>").getBytes(charset);

        // 11 elements of 65 units each: more than the units of 11 elements, fewer than of 12.
        withinElements(12, () -> parser.parseStream(new ByteArrayInputStream(bytes)));
        assertExceeded(
            Limit.ELEMENTS,
            () -> withinElements(11, () -> parser.parseStream(new ByteArrayInputStream(bytes))),
            charset + " " + name);
    }

    @Test
    public void theElementsOfEveryPartOfAConversionCountTogether() {
        assertExceeded(Limit.ELEMENTS, () -> withinElements(10, () -> {
            parse(elements(5));
            return parse(elements(5));
        }));
    }

    @Test
    public void aNamespaceUriWithoutAPrefixCountsItsCharactersWithEachElementNamedWithIt() throws IOException {
        String uri = repeat("u", 100);
        // 64 + 1 + 100 for each element named with the URI, 16 + 1 + 100 for the declaration.
        String xml = "<a:b xmlns:a=\"" + uri + "\">" + repeat("<a:b/>", 9) + "</a:b>";

        withinElements(30, () -> parse(xml));
        assertExceeded(Limit.ELEMENTS, () -> withinElements(27, () -> parse(xml)));
    }

    @Test
    public void aRelationshipTargetCountsItsCharactersEachTimeAReferenceLooksItUp() throws IOException {
        Relationships relationships = new Relationships(list(new Relationship("rId1", repeat("t", 64), "type")));

        withinElements(2, () -> lookUp(relationships, 2));
        assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> lookUp(relationships, 3)));
    }

    private static String lookUp(Relationships relationships, int times) {
        String target = null;
        for (int index = 0; index < times; index++) {
            target = relationships.findTargetByRelationshipId("rId1");
        }
        return target;
    }

    @Test
    public void aContentTypeCountsItsCharactersEachTimeAnImageLooksItUp() throws IOException {
        ContentTypes contentTypes = new ContentTypes(map("png", repeat("t", 64)), Collections.emptyMap());

        withinElements(2, () -> lookUp(contentTypes, 2));
        assertExceeded(Limit.ELEMENTS, () -> withinElements(2, () -> lookUp(contentTypes, 3)));
    }

    private static Optional<String> lookUp(ContentTypes contentTypes, int times) {
        Optional<String> contentType = Optional.empty();
        for (int index = 0; index < times; index++) {
            contentType = contentTypes.findContentType("word/media/image.png");
        }
        return contentType;
    }

    @Test
    public void distinctNamesAtTheLimitPassAndOneMoreIsTooMany() throws IOException {
        // The names of `<a><b1/>...</a>` are a, b1... and the empty namespace URI.
        withinNames(10, () -> parse(names(8)));

        assertExceeded(Limit.NAMES, () -> withinNames(10, () -> parse(names(9))));
    }

    @Test
    public void aNameRepeatedInAPartCountsOnce() throws IOException {
        withinNames(3, () -> parse("<a>" + repeat("<b/>", 100) + "</a>"));
    }

    @Test
    public void theNamesOfEachPartAddUpEvenTheSameNames() throws IOException {
        // Each parser holds its own reference to each name of its part: 5 names each here.
        withinNames(10, () -> {
            parse(names(3));
            return parse(names(3));
        });

        assertExceeded(Limit.NAMES, () -> withinNames(10, () -> {
            parse(names(4));
            return parse(names(4));
        }));
    }

    @Test
    public void attributeNamesPrefixesNamespacesAndProcessingInstructionTargetsAreNames() {
        for (String xml : list(
            "<a b1=\"\" b2=\"\" b3=\"\" b4=\"\"/>",
            "<a xmlns:p=\"u\"><p:b/><p:c/></a>",
            "<a><?b1 x?><?b2 x?><?b3 x?><?b4 x?></a>"
        )) {
            assertExceeded(Limit.NAMES, () -> withinNames(4, () -> parse(xml)), xml);
        }
    }

    @Test
    public void htmlAtItsLimitPassesAndOneCharacterMoreIsTooLong() throws IOException {
        List<HtmlNode> html = list(Html.element("p", list(Html.text("xxx"))));

        // `<p>xxx</p>` is 10 characters.
        assertEquals("<p>xxx</p>", withinHtml(10, () -> Html.write(html)));
        assertExceeded(Limit.HTML, () -> withinHtml(9, () -> Html.write(html)));
    }

    @Test
    public void anAttributeWrittenOverTheHtmlLimitIsTooLong() {
        List<HtmlNode> html = list(Html.element("a", map("href", repeat("x", 100)), list(Html.text("x"))));

        assertExceeded(Limit.HTML, () -> withinHtml(50, () -> Html.write(html)));
    }

    @Test
    public void escapedTextAndAttributeValuesCountAtTheirEscapedLength() throws IOException {
        List<HtmlNode> html = list(Html.element("p", map("title", "\"&"), list(Html.text("<&>"))));
        String written = "<p title=\"&quot;&amp;\">&lt;&amp;&gt;</p>";

        assertEquals(written, withinHtml(written.length(), () -> Html.write(html)));
        assertExceeded(Limit.HTML, () -> withinHtml(written.length() - 1, () -> Html.write(html)));
    }

    @Test
    public void aQuotationMarkInTextIsNotEscapedAndCountsAsOneCharacter() throws IOException {
        List<HtmlNode> html = list(Html.text("\""));

        assertEquals("\"", withinHtml(1, () -> Html.write(html)));
        assertExceeded(Limit.HTML, () -> withinHtml(0, () -> Html.write(html)));
    }

    @Test
    public void aValueOverTheHtmlLimitIsRefusedBeforeItIsEscaped() {
        // Escaped, the text would take four times its length; refused, it takes next to nothing.
        String text = repeat(">", 2_000_000);
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getThreadAllocatedBytes(Thread.currentThread().getId());

        assertExceeded(Limit.HTML, () -> withinHtml(1_000, () -> Html.write(list(Html.text(text)))));

        long allocated = threads.getThreadAllocatedBytes(Thread.currentThread().getId()) - before;
        assertTrue(allocated < text.length(), allocated + " bytes");
    }

    @Test
    public void aStyleIsDescribedWithItsIdAndNameCutToTheirFirst100Characters() {
        Style style = new Style(repeat("i", 1_000), Optional.of(repeat("n", 1_000)));

        assertEquals(repeat("n", 100) + " (Style ID: " + repeat("i", 100) + ")", style.describe());
        assertEquals("Name (Style ID: Id)", new Style("Id", Optional.of("Name")).describe());
    }

    @Test
    public void nothingIsCountedOutsideAConversionWithLimits() {
        parse(elements(10_000));
        parse(names(10_000));
        Html.write(list(Html.text(repeat("x", 10_000))));
    }

    @Test
    public void aConversionThatDropsTheFailureFailsAsTooLarge() {
        assertExceeded(Limit.ELEMENTS, () -> withinElements(1, () -> {
            try {
                parse(elements(2));
            } catch (RuntimeException ignored) {
                // The conversion carries on without the part.
            }
            return "converted";
        }));
    }

    @Test
    public void aLimitExceededStopsTheParseAndEveryLaterOne() {
        boolean[] laterPartParsed = {false};

        assertExceeded(Limit.NAMES, () -> withinNames(2, () -> {
            try {
                parse(names(5));
            } catch (RuntimeException ignored) {
                // The conversion carries on without the part.
            }
            parse("<a/>");
            laterPartParsed[0] = true;
            return null;
        }));
        assertFalse(laterPartParsed[0]);
    }

    @Test
    public void otherFailuresOfAConversionPassThroughUnchanged() {
        IOException failure = new IOException("failure");

        IOException thrown = assertThrows(IOException.class, () -> withinHtml(NO_LIMIT, () -> {
            throw failure;
        }));

        assertSame(failure, thrown);
    }

    @Test
    public void aNestedConversionDoesNotChangeTheLimitsOfTheConversionAroundIt() {
        assertExceeded(Limit.ELEMENTS, () -> withinElements(10, () -> {
            withinElements(1_000, () -> parse(elements(20)));
            return parse(elements(10));
        }));
    }

    @Test
    public void theMessageNamesOnlyTheLimit() {
        ExceededException exceeded = assertThrows(
            ExceededException.class,
            () -> withinNames(1, () -> parse("<SECRET/>")));

        assertEquals("Conversion limit exceeded: NAMES", exceeded.getMessage());
    }

    @Test
    public void negativeLimitsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> withinHtml(-1, () -> null));
    }

    private Object parse(String xml) {
        return parser.parseString(xml);
    }

    private static <T> T withinElements(long maxElements, ConversionLimits.Conversion<T> conversion) throws IOException {
        return ConversionLimits.within(maxElements, NO_LIMIT, NO_LIMIT, conversion);
    }

    private static <T> T withinNames(long maxNames, ConversionLimits.Conversion<T> conversion) throws IOException {
        return ConversionLimits.within(NO_LIMIT, maxNames, NO_LIMIT, conversion);
    }

    private static <T> T withinHtml(long maxHtmlLength, ConversionLimits.Conversion<T> conversion) throws IOException {
        return ConversionLimits.within(NO_LIMIT, NO_LIMIT, maxHtmlLength, conversion);
    }

    private interface Block {
        void run() throws IOException;
    }

    private static void assertExceeded(Limit limit, Block block) {
        assertExceeded(limit, block, "");
    }

    private static void assertExceeded(Limit limit, Block block, String message) {
        ExceededException thrown = assertThrows(ExceededException.class, block::run, message);
        assertEquals(limit, thrown.getLimit(), message);
    }

    /** {@code count} elements with one-character names: a root element holding {@code count} minus one. */
    private static String elements(int count) {
        return "<a>" + repeat("<b/>", count - 1) + "</a>";
    }

    /** A root element {@code a} holding {@code count} elements of distinct names. */
    private static String names(int count) {
        StringBuilder xml = new StringBuilder("<a>");
        for (int index = 1; index <= count; index++) {
            xml.append("<b").append(index).append("/>");
        }
        return xml.append("</a>").toString();
    }

    private static String repeat(String value, int count) {
        StringBuilder repeated = new StringBuilder(value.length() * count);
        for (int index = 0; index < count; index++) {
            repeated.append(value);
        }
        return repeated.toString();
    }
}
