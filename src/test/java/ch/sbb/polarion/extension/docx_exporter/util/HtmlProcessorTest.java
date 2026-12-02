package ch.sbb.polarion.extension.docx_exporter.util;

import ch.sbb.polarion.extension.docx_exporter.TestStringUtils;
import ch.sbb.polarion.extension.docx_exporter.rest.model.conversion.ExportParams;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.localization.Language;
import ch.sbb.polarion.extension.docx_exporter.rest.model.settings.localization.LocalizationModel;
import ch.sbb.polarion.extension.docx_exporter.settings.LocalizationSettings;
import ch.sbb.polarion.extension.docx_exporter.util.html.HtmlLinksHelper;
import ch.sbb.polarion.extension.generic.settings.SettingId;
import ch.sbb.polarion.extension.generic.test_extensions.BundleJarsPrioritizingRunnableMockExtension;
import com.polarion.core.boot.PolarionProperties;
import lombok.SneakyThrows;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith({MockitoExtension.class, BundleJarsPrioritizingRunnableMockExtension.class})
@SuppressWarnings({"ConstantConditions", "HttpUrlsUsage"})
class HtmlProcessorTest {

    @Mock
    private DocxExporterFileResourceProvider fileResourceProvider;
    @Mock
    private LocalizationSettings localizationSettings;
    @Mock
    private HtmlLinksHelper htmlLinksHelper;

    @InjectMocks
    private HtmlProcessor processor;

    @BeforeEach
    void init() {
        Map<String, String> deTranslations = Map.of(
                "draft", "Entwurf",
                "not reviewed", "Nicht überprüft"
        );
        Map<String, String> frTranslations = Map.of(
                "draft", "Projet",
                "not reviewed", "Non revu"
        );
        Map<String, String> itTranslations = Map.of(
                "draft", "Bozza",
                "not reviewed", "Non rivisto"
        );
        LocalizationModel localizationModel = new LocalizationModel(deTranslations, frTranslations, itTranslations);

        lenient().when(localizationSettings.load(anyString(), any(SettingId.class))).thenReturn(localizationModel);
        // by default every resource inlines to itself, so that a test which is not about resources
        // keeps its urls. A url which does not inline is replaced by a placeholder, see inlineBase64Resources.
        lenient().when(fileResourceProvider.getResourceAsBase64String(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void renumberCaptionsRestoresDomOrderTest() {
        // Reproduces the Polarion numbering bug: a work item owns a table (rendered second, so numbered "2")
        // followed by a macro that re-renders the same rich text (rendered first during the wiki phase, so
        // numbered "1"). In DOM order the work item's own caption comes first but carries the higher number.
        String html = """
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">2<a name="dlecaption_5"></a></span> Own table</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">1<a name="dlecaption_6"></a></span> Macro copy</p>
                """;
        Document document = JSoupUtils.parseHtml(html);

        processor.renumberCaptions(document);

        Elements captions = document.select("span.polarion-rte-caption[data-sequence]");
        assertEquals("1", captions.get(0).childNodes().stream().filter(TextNode.class::isInstance).findFirst().map(n -> ((TextNode) n).text()).orElse(null));
        assertEquals("2", captions.get(1).childNodes().stream().filter(TextNode.class::isInstance).findFirst().map(n -> ((TextNode) n).text()).orElse(null));
    }

    @Test
    void renumberCaptionsKeepsSequencesIndependentTest() {
        // Each sequence (Table, Figure, ...) is numbered independently, following DOM order within the sequence.
        String html = """
                <p class="polarion-rte-caption-paragraph">Figure <span data-sequence="Figure" class="polarion-rte-caption">3</span> Fig A</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">2</span> Tab A</p>
                <p class="polarion-rte-caption-paragraph">Figure <span data-sequence="Figure" class="polarion-rte-caption">9</span> Fig B</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">7</span> Tab B</p>
                """;
        Document document = JSoupUtils.parseHtml(html);

        processor.renumberCaptions(document);

        Elements captions = document.select("span.polarion-rte-caption[data-sequence]");
        assertEquals("1", captions.get(0).text()); // Figure 1
        assertEquals("1", captions.get(1).text()); // Table 1
        assertEquals("2", captions.get(2).text()); // Figure 2
        assertEquals("2", captions.get(3).text()); // Table 2
    }

    @Test
    void renumberCaptionsLeavesNonNumericSpansUntouchedTest() {
        // Captions without a resolved number (e.g. an editor placeholder) must not be rewritten.
        String html = """
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">#</span> Placeholder</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">5</span> Real</p>
                """;
        Document document = JSoupUtils.parseHtml(html);

        processor.renumberCaptions(document);

        Elements captions = document.select("span.polarion-rte-caption[data-sequence]");
        assertEquals("#", captions.get(0).text());
        assertEquals("1", captions.get(1).text());
    }

    @Test
    void renumberCaptionsHandlesEdgeCasesTest() {
        // - empty data-sequence: skipped, left untouched
        // - caption without a text node (only an anchor): skipped, no exception
        // - caption already carrying the correct number: left untouched (no needless rewrite)
        String html = """
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="" class="polarion-rte-caption">4</span> Empty sequence</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption"><a name="dlecaption_1"></a></span> No number</p>
                <p class="polarion-rte-caption-paragraph">Table <span data-sequence="Table" class="polarion-rte-caption">1</span> Already correct</p>
                """;
        Document document = JSoupUtils.parseHtml(html);

        processor.renumberCaptions(document);

        Elements captions = document.select("span.polarion-rte-caption[data-sequence]");
        assertEquals("4", captions.get(0).text());       // empty sequence untouched
        assertEquals("", captions.get(1).text().trim()); // no text node, still no number
        assertEquals("1", captions.get(2).text());       // first real "Table" caption, already 1
    }

    @Test
    void cutLocalUrlsTest() {
        String img = "<img title=\"diagram_123.png\" src=\"data:image/png;BASE64Content\" />";
        String imgInsideA = String.format("<a href=\"http://localhost/polarion/module-attachment/elibrary/some-path\">%s</a>", img);
        Document document = JSoupUtils.parseHtml(imgInsideA);
        processor.cutLocalUrls(document);
        assertEquals(img, document.body().html());

        String span = "<span id=\"PLANID_Version_1_0\" title=\"Version 1.0 (Version_1_0) (2017-03-31)\" class=\"polarion-Plan\">Version 1.0<span> (2017-03-31)</span></span>";
        String spanInsideA = String.format("<a href=\"http://localhost/polarion/#/project/elibrary/another-path\">%s</a>", span);
        document = JSoupUtils.parseHtml(spanInsideA);
        processor.cutLocalUrls(document);
        assertEquals(span, document.body().html());
    }

    @Test
    @SneakyThrows
    void cutLocalUrlsWithRolesFilteringTest() {
        when(localizationSettings.load(any(), any(SettingId.class))).thenReturn(new LocalizationModel(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()));

        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/cutLocalUrlsWithRolesFilteringBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/cutLocalUrlsWithRolesFilteringAfterProcessing.html")) {

            ExportParams exportParams = getExportParams();
            exportParams.setCutLocalUrls(true);

            String invalidHtml = new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8);

            List<String> selectedRoles = Arrays.asList("has parent", "is parent of", "depends on", "blocks", "verifies", "is verified by");
            // Spaces and new lines are removed to exclude difference in space characters
            String fixedHtml = processor.processHtmlForExport(invalidHtml, exportParams, selectedRoles);
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void rewritePolarionUrlsTest() {
        String anchor = "<a id=\"work-item-anchor-testProject/12345\"></a>";
        String link = "<a href=\"http://localhost/polarion/#/project/testProject/workitem?id=12345\">Work Item 12345</a>";
        String htmlWithAnchor = anchor + link;
        String expected = anchor + "<a href=\"#work-item-anchor-testProject/12345\">Work Item 12345</a>";

        Document document = JSoupUtils.parseHtml(htmlWithAnchor);
        processor.rewritePolarionUrls(document);
        assertEquals(expected, document.body().html());

        String wikiLink = "<a href=\"http://localhost/polarion/#/project/testProject/wiki/Specification/LinkedWorkItems?selection=12345\">Work Item 12345</a>";
        String htmlWithWikiAnchor = anchor + wikiLink;
        document = JSoupUtils.parseHtml(htmlWithWikiAnchor);
        processor.rewritePolarionUrls(document);
        assertEquals(expected, document.body().html());

        document = JSoupUtils.parseHtml(link);
        processor.rewritePolarionUrls(document);
        assertEquals(link, document.body().html());

        link = "<a href=\"http://localhost/polarion/#/project/testProject\">Work Item 12345</a>";
        document = JSoupUtils.parseHtml(link);
        assertEquals(link, document.body().html());

        link = "<a href=\"http://localhost/polarion/testProject\">Work Item 12345</a>";
        document = JSoupUtils.parseHtml(link);
        assertEquals(link, document.body().html());
    }

    @Test
    @SneakyThrows
    void cutEmptyChaptersTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/emptyChaptersBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/emptyChaptersAfterProcessing.html")) {

            Document invalidDocument = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            // Spaces and new lines are removed to exclude difference in space characters
            String fixedHtml = processor.cutEmptyChapters(invalidDocument).body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @ParameterizedTest
    @MethodSource("headingNumbers")
    void cutHeadingNumbersTest(String html, String expected) {
        Document document = JSoupUtils.parseHtml(html);
        processor.cutHeadingNumbers(document, Set.of(1, 2, 3, 4, 5, 6));
        assertEquals(expected, document.body().html());
    }

    private static final String NUMBER_START = "<span id=\"polarion_editor_fields_container_start\"><span id=\"polarion_editor_field=outlineNumber\">";
    private static final String NUMBER_END = "</span> </span>";

    private static Stream<Arguments> headingNumbers() {
        return Stream.of(
                Arguments.of("<h2 id=\"ch1\">" + NUMBER_START + "1.2" + NUMBER_END + "Chapter</h2>", "<h2 id=\"ch1\">Chapter</h2>"),
                Arguments.of("<h6>" + NUMBER_START + "1.2.3.4.5.6" + NUMBER_END + "Chapter</h6>", "<h6>Chapter</h6>"),
                // a numbering prefix of the document
                Arguments.of("<h2>" + NUMBER_START + "REQ-1.2" + NUMBER_END + "Chapter</h2>", "<h2>Chapter</h2>"),
                // the work item anchor precedes the number
                Arguments.of("<h2><a id=\"work-item-anchor-elibrary/EL-1\"></a>" + NUMBER_START + "1.1" + NUMBER_END + "Chapter</h2>",
                        "<h2><a id=\"work-item-anchor-elibrary/EL-1\"></a>Chapter</h2>"),
                // the markup as an export renders it, with line breaks and indentation
                Arguments.of("""
                                <h1 id="EL-124">
                                    <a id="work-item-anchor-elibrary/EL-124"></a>
                                    <span class="polarion-dle-workitem-fields-start" contenteditable="false" id="polarion_editor_fields_container_start" onmousedown="return false;">
                                        <span contenteditable="false" id="polarion_editor_field=outlineNumber" onmousedown="return false;">1</span>
                                         \s
                                    </span>
                                    Introduction
                                </h1>""",
                        """
                                <h1 id="EL-124">
                                    <a id="work-item-anchor-elibrary/EL-124"></a>
                                   \s
                                    Introduction
                                </h1>"""),
                // a non-breaking space separates the number from the heading's text
                Arguments.of("<h1><a id=\"a1\"></a><span id=\"polarion_editor_fields_container_start\" class=\"polarion-dle-workitem-fields-start\">"
                                + "<span id=\"polarion_editor_field=outlineNumber\">1</span>&nbsp; </span> Table of Figures</h1>",
                        "<h1><a id=\"a1\"></a> Table of Figures</h1>"),
                // Polarion leaves the outline number mark out on some headings, the fields container marks the number then
                Arguments.of("<h1><a id=\"a2\"></a><span class=\"polarion-dle-workitem-fields-start\" contenteditable=\"false\">"
                                + "<span contenteditable=\"false\">2</span>&nbsp; </span> System Components</h1>",
                        "<h1><a id=\"a2\"></a> System Components</h1>"),
                Arguments.of("<h2><span class=\"polarion-dle-workitem-fields-start\"><span>REQ-2.1</span>&nbsp;</span>Terms</h2>", "<h2>Terms</h2>"),
                // the fields container holding something else than a number
                Arguments.of("<h2><span class=\"polarion-dle-workitem-fields-start\"><span>EL-1</span> - </span>Chapter</h2>",
                        "<h2><span class=\"polarion-dle-workitem-fields-start\"><span>EL-1</span> - </span>Chapter</h2>"),
                Arguments.of("<h2><span class=\"polarion-dle-workitem-fields-start\"><span>Draft</span> </span>Chapter</h2>",
                        "<h2><span class=\"polarion-dle-workitem-fields-start\"><span>Draft</span> </span>Chapter</h2>"),
                // nested spans which are not marked as the outline number are content of the heading, whatever they contain
                Arguments.of("<h2><span><span>2024</span></span> results</h2>", "<h2><span><span>2024</span></span> results</h2>"),
                Arguments.of("<h2><span><span>1.2</span></span>Chapter</h2>", "<h2><span><span>1.2</span></span>Chapter</h2>"),
                Arguments.of("<h2><span id=\"polarion_editor_fields_container_start\"><span id=\"polarion_editor_field=id\">EL-1</span> - </span>Chapter</h2>",
                        "<h2><span id=\"polarion_editor_fields_container_start\"><span id=\"polarion_editor_field=id\">EL-1</span> - </span>Chapter</h2>"),
                // not in front of the heading
                Arguments.of("<h2>Chapter " + NUMBER_START + "1.2" + NUMBER_END + "</h2>", "<h2>Chapter " + NUMBER_START + "1.2" + NUMBER_END + "</h2>"),
                // not a heading
                Arguments.of("<p>" + NUMBER_START + "1.2" + NUMBER_END + "Text</p>", "<p>" + NUMBER_START + "1.2" + NUMBER_END + "Text</p>"),
                // a heading without a number
                Arguments.of("<h2>Chapter</h2>", "<h2>Chapter</h2>")
        );
    }

    @Test
    @SneakyThrows
    void cutHeadingNumbersOfRenderedDocumentTest() {
        // A document as Polarion renders it, where only the first heading carries the outline number mark
        try (InputStream html = this.getClass().getResourceAsStream("/pandoc/html/tableOfFigures.html")) {
            Document document = JSoupUtils.parseHtml(new String(html.readAllBytes(), StandardCharsets.UTF_8));

            processor.cutHeadingNumbers(document, Set.of(1));

            List<String> headings = document.select("h1, h2, h3, h4, h5, h6").eachText();
            assertEquals(List.of("Table of Figures", "System Components", "Network Topology", "Security Model"), headings);
        }
    }

    @Test
    void cutHeadingNumbersOnlyOfLevelsNumberedByTemplateTest() {
        // Polarion's h2 and h3 are first and second level headings
        String html = "<h2>" + NUMBER_START + "1" + NUMBER_END + "First</h2><h3>" + NUMBER_START + "1.1" + NUMBER_END + "Second</h3>";

        String onlyFirstLevel = processor.processHtmlForExport(html, getExportParams(), List.of(), Set.of(1), null);
        assertTrue(onlyFirstLevel.contains("<h1 style=\"font-weight:bold;\">First</h1>"), onlyFirstLevel);
        assertTrue(onlyFirstLevel.contains("1.1"), onlyFirstLevel);

        String noLevel = processor.processHtmlForExport(html, getExportParams(), List.of(), Set.of(), null);
        assertTrue(noLevel.contains(">1<") && noLevel.contains("1.1"), noLevel);
    }

    @Test
    @SneakyThrows
    void cutHeadingNumbersKeepsSelectedChaptersTest() {
        when(localizationSettings.load(any(), any(SettingId.class))).thenReturn(new LocalizationModel(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()));

        ExportParams exportParams = getExportParams();
        exportParams.setChapters(List.of("2"));

        // Polarion's h2 is a first level heading, chapters are selected by their numbers before the numbers are removed
        String html = "<h2>" + NUMBER_START + "1" + NUMBER_END + "First</h2><p>first text</p><h2>" + NUMBER_START + "2" + NUMBER_END + "Second</h2><p>second text</p>";
        String fixedHtml = processor.processHtmlForExport(html, exportParams, List.of(), Set.of(1), null);

        assertFalse(fixedHtml.contains("First"));
        assertTrue(fixedHtml.contains("<h1 style=\"font-weight:bold;\">Second</h1>"), fixedHtml);
        assertTrue(fixedHtml.contains("second text"));
    }

    @Test
    @SneakyThrows
    void cutEmptyWIAttributesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/emptyWIAttributesBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/emptyWIAttributesAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.cutEmptyWIAttributes(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void properTableHeadsTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/invalidTableHeads.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/validTableHeads.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.fixTableHeads(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    void convertPolarionFormulasDisplayTest() {
        String latex = "\\left(\\frac{a}{b+c}\\right)^{2}";
        String html = "<p>before <img class=\"polarion-rte-formula\" src=\"data:image/svg+xml;base64,ZHVtbXk=\" data-inline=\"false\" data-source=\"" + latex + "\"> after</p>";

        Document document = JSoupUtils.parseHtml(html);
        processor.convertPolarionFormulas(document);

        assertEquals(
                "<p>before <script type=\"math/tex; mode=display\">" + latex + "</script> after</p>",
                LatexUtils.unwrapMathScriptCdata(document.body().html())
        );
    }

    @Test
    void convertPolarionFormulasInlineTest() {
        // Polarion omits data-inline for inline formulas; the attribute is only emitted (as "false") for display formulas.
        String latex = "x^{2} + y^{2}";
        String html = "<p>before <img class=\"polarion-rte-formula\" src=\"data:image/svg+xml;base64,ZHVtbXk=\" data-source=\"" + latex + "\"> after</p>";

        Document document = JSoupUtils.parseHtml(html);
        processor.convertPolarionFormulas(document);

        // A zero-width space is prepended to the script tag so Word renders the formula as true inline math.
        assertEquals(
                "<p>before \u200B<script type=\"math/tex\">" + latex + "</script> after</p>",
                LatexUtils.unwrapMathScriptCdata(document.body().html())
        );
    }

    @Test
    void convertPolarionFormulasPreservesSpecialCharactersRawTest() {
        // LaTeX uses '<' and '>' as comparison operators, and '&' as the column separator in aligned/array environments.
        // All three must reach Pandoc raw; Pandoc reads <script type="math/tex"> as HTML raw text and does not decode entities,
        // so the HTML-escaped forms '&lt;' / '&gt;' / '&amp;' would end up as literal characters and break the math.
        String latex = "a < b \\text{ and } c > d \\text{ with } x &= y";
        String attrValue = latex.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String html = "<p><img class=\"polarion-rte-formula\" data-inline=\"false\" data-source=\"" + attrValue + "\"></p>";

        Document document = JSoupUtils.parseHtml(html);
        processor.convertPolarionFormulas(document);

        String serialized = LatexUtils.unwrapMathScriptCdata(document.body().html());
        int scriptStart = serialized.indexOf(">", serialized.indexOf("<script")) + 1;
        int scriptEnd = serialized.indexOf("</script>");
        String scriptBody = serialized.substring(scriptStart, scriptEnd);
        assertEquals(latex, scriptBody, "Expected raw LaTeX (no HTML-escaped entities) inside the script body, got: " + scriptBody);
    }

    @ParameterizedTest
    @CsvSource({
            "<br/>",
            "<br>",
            "<br />",
            "<BR/>",
            "<Br />"
    })
    void convertPolarionFormulasStripsBrTagVariants(String brVariant) {
        // Polarion serializes soft line breaks inside formula data-source attributes as <br> tags. The attribute value is a raw
        // string (Jsoup does not HTML-parse attribute contents), so the stripping must be case-insensitive and tolerate the
        // optional space and self-closing slash. LaTeX would otherwise render the literal "<br/>" text into the formula.
        // Each <br> is replaced with a single space (not removed): a space is ignored in LaTeX math mode but preserves token
        // boundaries, so a control word followed by a soft break (e.g. "\cr<br/>a_{21}") does not collapse into an undefined
        // control sequence ("\cra_{21}") that would make pandoc's texmath fail to parse the whole formula.
        String latex = "a" + brVariant + "b";
        String html = "<p><img class=\"polarion-rte-formula\" data-inline=\"false\" data-source=\"" + latex + "\"></p>";

        Document document = JSoupUtils.parseHtml(html);
        processor.convertPolarionFormulas(document);

        String serialized = LatexUtils.unwrapMathScriptCdata(document.body().html());
        int scriptStart = serialized.indexOf(">", serialized.indexOf("<script")) + 1;
        int scriptEnd = serialized.indexOf("</script>");
        String scriptBody = serialized.substring(scriptStart, scriptEnd);
        assertEquals("a b", scriptBody);
    }

    @Test
    void convertPolarionFormulasKeepsOtherImagesAndFormulasWithoutSourceTest() {
        String html = "<p><img src=\"data:image/png;base64,ZHVtbXk=\" />" +
                "<img class=\"polarion-rte-formula\" src=\"data:image/svg+xml;base64,ZHVtbXk=\" /></p>";

        Document document = JSoupUtils.parseHtml(html);
        processor.convertPolarionFormulas(document);

        assertEquals(html, document.body().html());
    }

    @Test
    @SneakyThrows
    void applyBoldStylesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/boldStylesBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/boldStylesAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.applyBoldStyles(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    void adjustStylesTest() {
        Document document = JSoupUtils.parseHtml("""
                <table class="polarion-dle-workitem-fields-end-table"><tbody><tr>
                <td class="polarion-dle-workitem-fields-end-table-label" style="width: 20%">Priority</td>
                <td class="polarion-dle-workitem-fields-end-table-value">Medium</td>
                <td class="polarion-dle-workitem-fields-end-table-value" style="border: 2px dashed red">Own border</td>
                <td>Other cell</td>
                </tr></tbody></table>""");

        processor.adjustStyles(document);

        Elements cells = document.select("td");
        assertEquals("width:20%;border:1px solid #CCCCCC;", cells.get(0).attr("style").replace("\n", ""));
        assertEquals("border:1px solid #CCCCCC;", cells.get(1).attr("style"));
        assertEquals("border: 2px dashed red", cells.get(2).attr("style"));
        assertFalse(cells.get(3).hasAttr("style"));
    }

    @Test
    void alignIconsTest() {
        Document document = JSoupUtils.parseHtml("""
                <span class="polarion-JSEnumOption" title="Draft"><img style="vertical-align:bottom;border:0px;margin-right:2px;" src="draft.gif" alt="">Draft</span>
                <a href="#"><span style="white-space:nowrap;"><img src="doc.png" class="polarion-Icons polarion-no-style-cleanup"></span>Specification</a>
                <img src="own.png" class="polarion-Icons" style="vertical-align: top; margin-right: 5px">
                <img src="other.png" style="vertical-align: bottom">""");

        processor.alignIcons(document);

        Elements images = document.select("img");
        assertEquals("vertical-align:middle;border:0px;margin-right:2px;", images.get(0).attr("style").replace("\n", ""));
        assertEquals("vertical-align:middle;margin-right:2px;", images.get(1).attr("style").replace("\n", ""));
        assertEquals("vertical-align:top;margin-right:5px;", images.get(2).attr("style").replace("\n", ""));
        assertEquals("vertical-align: bottom", images.get(3).attr("style"));
    }

    @Test
    void keepEnumValuesOnOneLineTest() {
        Document document = JSoupUtils.parseHtml("""
                <div class="polarion-dle-workitem-fields-end"><span class="polarion-JSEnumOption" title="Draft"><img src="draft.gif" alt="">Draft</span></div>
                <div class="polarion-dle-workitem-fields-end"><span class="polarion-JSEnumOption" style="color: red">In Progress</span></div>
                <table class="polarion-dle-workitem-fields-end-table"><tr><td><span class="polarion-JSEnumOption">Must Have</span></td></tr></table>
                <span class="polarion-JSEnumOption">Open</span>""");

        processor.keepEnumValuesOnOneLine(document);

        Elements enumValues = document.select("span.polarion-JSEnumOption");
        assertEquals("white-space:nowrap;", enumValues.get(0).attr("style").replace("\n", ""));
        assertEquals("color:red;white-space:nowrap;", enumValues.get(1).attr("style").replace("\n", ""));
        assertFalse(enumValues.get(2).hasAttr("style"));
        assertFalse(enumValues.get(3).hasAttr("style"));
    }

    @Test
    void convertFontAwesomeIconsTest() {
        String chartColumn = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 512 512\"><path d=\"M0 0\"/></svg>";
        String bell = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 448 512\"><path d=\"M0 0\"/></svg>";
        when(fileResourceProvider.getResourceAsBytes(anyString())).thenReturn(new byte[0]);
        when(fileResourceProvider.getResourceAsBytes("/polarion/ria/fontawesome-6.2.0/svgs/solid/chart-column.svg")).thenReturn(chartColumn.getBytes(StandardCharsets.UTF_8));
        when(fileResourceProvider.getResourceAsBytes("/polarion/ria/fontawesome-6.2.0/svgs/regular/bell.svg")).thenReturn(bell.getBytes(StandardCharsets.UTF_8));
        when(fileResourceProvider.getResourceAsBytes("/polarion/ria/fontawesome-6.2.0/svgs/solid/malformed.svg"))
                .thenReturn("<svg viewBox=\"0 0 1.2.3 512\"></svg>".getBytes(StandardCharsets.UTF_8));
        when(fileResourceProvider.getResourceAsBytes("/polarion/ria/fontawesome-6.2.0/svgs/solid/flat.svg"))
                .thenReturn("<svg viewBox=\"0 0 512 0\"></svg>".getBytes(StandardCharsets.UTF_8));
        when(fileResourceProvider.getResourceAsBytes("/polarion/ria/fontawesome-6.2.0/svgs/solid/nothing.svg")).thenReturn(null);
        Document document = JSoupUtils.parseHtml("""
                <span class="polarion-Plan"><i id="plan-icon" class="fa-solid fa-chart-column polarion-font-icon-relative" style="color: #16A085"></i>Version 1.0</span>
                <span style="color: red"><i class="fa-fw far fa-bell" style="color: inherit"></i>Inherited</span>
                <i class="fa fa-chart-column"></i>
                <i class="fa-solid fa-unknown"></i>
                <i class="fa-solid fa-chart-column">text</i>
                <span style="color: blue"><i class="fa-solid fa-chart-column" style="color: 'red'"></i></span>
                <i class="fa fa-regular fa-bell"></i>
                <i class="fa-solid fa-malformed"></i>
                <i class="fa-solid fa-chart-column"><span></span></i>
                <i class="fa-solid fa-flat"></i>
                <i class="fa-solid fa-nothing"></i>""");

        processor.convertFontAwesomeIcons(document);

        Elements images = document.select("img");
        assertEquals(5, images.size());
        assertEquals("<svg fill=\"#16A085\"" + chartColumn.substring(4), decodeSvg(images.get(0)));
        assertEquals("width: 16px; height: 16px;", images.get(0).attr("style"));
        assertEquals("fa-solid fa-chart-column polarion-font-icon-relative polarion-Icons", images.get(0).className());
        assertEquals("plan-icon", images.get(0).id());
        assertEquals("Version 1.0", images.get(0).parent().text());
        assertEquals("<svg fill=\"red\"" + bell.substring(4), decodeSvg(images.get(1)));
        assertEquals("width: 14px; height: 16px;", images.get(1).attr("style"));
        assertEquals(chartColumn, decodeSvg(images.get(2)));
        assertEquals(chartColumn, decodeSvg(images.get(3)));
        assertEquals(bell, decodeSvg(images.get(4)));
        assertEquals(6, document.select("i").size());
        assertEquals("fa-solid fa-unknown", document.select("i").get(0).className());
        assertEquals("text", document.select("i").get(1).text());
        assertEquals("fa-solid fa-malformed", document.select("i").get(2).className());
        assertEquals(1, document.select("i").get(3).childrenSize());
        assertEquals("fa-solid fa-flat", document.select("i").get(4).className());
        assertEquals("fa-solid fa-nothing", document.select("i").get(5).className());
        // Each folder and name read once: chart-column, fw in vain, bell, unknown, malformed, flat and nothing
        verify(fileResourceProvider, times(7)).getResourceAsBytes(anyString());
    }

    @ParameterizedTest
    @CsvSource(value = {"448, 512, 0.875", "512, 512, 1.0", "512, 0, NULL", "abc, 512, NULL", "512, abc, NULL"}, nullValues = "NULL")
    void viewBoxAspectRatioTest(String width, String height, Double expected) {
        assertEquals(Optional.ofNullable(expected), HtmlProcessor.viewBoxAspectRatio(width, height));
    }

    private static String decodeSvg(Element image) {
        String src = image.attr("src");
        assertTrue(src.startsWith("data:image/svg+xml;base64,"));
        return new String(Base64.getDecoder().decode(src.substring(src.indexOf(',') + 1)), StandardCharsets.UTF_8);
    }

    @Test
    @SneakyThrows
    void adjustImageAlignmentTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/imageAlignmentBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/imageAlignmentAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.adjustImageAlignment(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void adjustCellWidthTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/cellWidthBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/cellWidthAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.adjustCellWidth(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void cutNotNeededChaptersTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/notNeededChaptersBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/notNeededChaptersAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.cutNotNeededChapters(document, List.of("3", "4", "7"));
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void removePageBreakAvoidsTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/withPageBreakAvoids.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/withoutPageBreakAvoids.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.removePageBreakAvoids(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void fixNumberedListsTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/invalidNumberedLists.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/validNumberedLists.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.fixNestedLists(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void localizeEnumsTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/localizeEnumsBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/localizeEnumsAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.localizeEnums(document, getExportParams());
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    void localizeEnumsPreservesIconForUncommonTextNodeShapesTest() {
        Map<String, String> deTranslations = new HashMap<>();
        deTranslations.put("draft", "Entwurf");
        deTranslations.put("", "Empty"); // matches an enum option that has no visible label
        when(localizationSettings.load(anyString(), any(SettingId.class)))
                .thenReturn(new LocalizationModel(deTranslations, Map.of(), Map.of()));

        // Label split into several text nodes around the icon: the localized value replaces the
        // first non-blank node and the trailing label node is removed, while the icon is kept.
        Document splitLabel = JSoupUtils.parseHtml("<span class=\"polarion-JSEnumOption\">dr<img src=\"/icon.gif\"/>aft</span>");
        processor.localizeEnums(splitLabel, getExportParams());
        Element splitSpan = splitLabel.selectFirst("span.polarion-JSEnumOption");
        assertEquals(1, splitSpan.select("img").size());
        assertEquals("Entwurf", splitSpan.text());
        assertEquals(1, splitSpan.textNodes().size());

        // Enum option that only carries an icon (no visible label): the localized value is
        // appended after the icon instead of being dropped.
        Document iconOnly = JSoupUtils.parseHtml("<span class=\"polarion-JSEnumOption\"><img src=\"/icon.gif\"/></span>");
        processor.localizeEnums(iconOnly, getExportParams());
        Element iconSpan = iconOnly.selectFirst("span.polarion-JSEnumOption");
        assertEquals(1, iconSpan.select("img").size());
        assertEquals("Empty", iconSpan.text());
        assertEquals("img", iconSpan.child(0).nodeName());
    }

    @Test
    @SneakyThrows
    void selectLinkedWorkItemTypesTableTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsTableBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsTableAfterProcessing.html")) {

            String invalidHtml = new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8);

            ExportParams exportParams = getExportParams();
            exportParams.setLinkedWorkitemRoles(List.of("has parent"));

            List<String> selectedRoleEnumValues = Arrays.asList("has parent", "is parent of");

            // Spaces and new lines are removed to exclude difference in space characters
            String fixedHtml = processor.processHtmlForExport(invalidHtml, exportParams, selectedRoleEnumValues);
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    void extractSuspectElementTest() {
        Element suspectIcon = Jsoup.parseBodyFragment("<span><img src=\"/polarion/ria/images/suspect.gif\"/></span>").body().firstElementChild();
        Element linkedWorkItem = Jsoup.parseBodyFragment("<span><a class=\"polarion-Hyperlink\"><img src=\"type.gif\"/>EL-1</a></span>").body().firstElementChild();
        Element deletedWorkItem = Jsoup.parseBodyFragment("<span><span><img src=\"unresolvable.gif\"/></span><span style=\"font-style: italic;\">EL-1</span></span>").body().firstElementChild();
        Element withoutIcon = Jsoup.parseBodyFragment("<span>no icon here</span>").body().firstElementChild();

        assertEquals(suspectIcon, processor.extractSuspectElement(suspectIcon));
        // The linked WorkItem element also holds an image, only the absence of a hyperlink tells them apart
        assertNull(processor.extractSuspectElement(linkedWorkItem));
        // A deleted WorkItem holds an image and no hyperlink either, only its text tells it apart from a suspect icon
        assertNull(processor.extractSuspectElement(deletedWorkItem));
        assertNull(processor.extractSuspectElement(withoutIcon));
        assertNull(processor.extractSuspectElement(new TextNode(" : ")));
        assertNull(processor.extractSuspectElement(null));
    }

    @Test
    void linkedWorkItemsOfADocumentInACollectionKeepTheirRevisions() {
        // Rendered inside a collection, Polarion names after each linked WorkItem the revision the collection holds the
        // document of that item at. The revision belongs to its link: it goes with a link which is filtered out, and
        // the comma separating two links follows it.
        String link = """
                <div style="display:inline-block;white-space:nowrap;"><span class="polarion-no-style-cleanup">%s</span></div>
                : <span class="polarion-no-style-cleanup"><a class="polarion-Hyperlink" href="#">%s</a></span> : %s
                """;
        Document document = Jsoup.parseBodyFragment("<span id=\"polarion_editor_field=linkedWorkItems\">"
                + link.formatted("has parent", "EL-145", "297610") + "<br/>"
                + link.formatted("is implemented by", "EL-105", "297608") + "<br/>"
                + link.formatted("is parent of", "EL-148", "297610")
                + "</span>");

        processor.filterNonTabularLinkedWorkItems(document, List.of("has parent", "is parent of"));

        assertEquals("has parent : EL-145 : 297610, is parent of : EL-148 : 297610", document.body().text());
    }

    @Test
    void extractRevisionNodeTest() {
        TextNode revision = new TextNode(" : 297608\n        ");

        assertEquals(revision, processor.extractRevisionNode(revision));
        // The colon between a role and its linked WorkItem is no revision, and neither is plain spacing
        assertNull(processor.extractRevisionNode(new TextNode("\n        : ")));
        assertNull(processor.extractRevisionNode(new TextNode("\n        ")));
        assertNull(processor.extractRevisionNode(Jsoup.parseBodyFragment("<br/>").body().firstElementChild()));
        assertNull(processor.extractRevisionNode(null));
    }

    @Test
    @SneakyThrows
    void suspectLinkedWorkItemTypesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsWithSuspectBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsWithSuspectAfterProcessing.html")) {

            String invalidHtml = new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8);

            ExportParams exportParams = getExportParams();
            exportParams.setLinkedWorkitemRoles(List.of("has parent"));

            List<String> selectedRoleEnumValues = Arrays.asList("has parent", "is parent of");

            // A suspect link renders an extra icon between the colon and the linked WorkItem. It must neither stop
            // the filtering of the remaining links nor stay behind when its own link is filtered out.
            String fixedHtml = processor.processHtmlForExport(invalidHtml, exportParams, selectedRoleEnumValues);
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void deletedLinkedWorkItemTypesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsWithDeletedBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsWithDeletedAfterProcessing.html")) {

            String invalidHtml = new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8);

            ExportParams exportParams = getExportParams();
            exportParams.setLinkedWorkitemRoles(List.of("has parent"));

            List<String> selectedRoleEnumValues = Arrays.asList("has parent", "is parent of");

            // A link to a deleted WorkItem is rendered without a hyperlink. It must neither stop the filtering of the
            // remaining links nor leave their role labels as block-level divs, which DOCX renders on separate lines.
            String fixedHtml = processor.processHtmlForExport(invalidHtml, exportParams, selectedRoleEnumValues);
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void deletedLinkedWorkItemRolesAreInlinedWithoutFilteringTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsWithDeletedBeforeProcessing.html")) {
            // Role filtering is off here, which is the configuration the reported bug occurs in: no group is removed
            // beforehand, so every role label of the work item follows the deleted link and must still be inlined.
            String fixedHtml = processor.processHtmlForExport(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8),
                    getExportParams(), Collections.emptyList());

            Document document = JSoupUtils.parseHtml(fixedHtml);
            assertTrue(document.select("div[style*=inline-block]").isEmpty(), "every role label must be inlined");
            assertEquals(4, document.select("span[style*=inline-block]").size());
        }
    }

    @Test
    void unrecognizedGroupDoesNotStopLinkedWorkItemProcessingTest() {
        // An unrecognized group placed before a valid one: aborting on it would leave the valid group untouched.
        String html = """
                <span id="polarion_editor_field=linkedWorkItems">
                  <div style="display:inline-block;"><span>is related to</span></div>
                  ; <span title="EL-2"><a class="polarion-Hyperlink" href="#EL-2">EL-2</a></span><br/>
                  <div style="display:inline-block;"><span>duplicates</span></div>
                  : <span title="EL-3"><a class="polarion-Hyperlink" href="#EL-3">EL-3</a></span>
                </span>
                """;

        Document document = JSoupUtils.parseHtml(html);
        processor.filterNonTabularLinkedWorkItems(document, List.of("has parent"));

        assertEquals(1, document.select("div[style*=inline-block]").size(), "the unrecognized group must be left alone");
        assertFalse(document.html().contains("duplicates"), "the group after it must still be filtered out");
    }

    @Test
    @SneakyThrows
    void unrecognizedGroupDoesNotStopRoleInliningTest() {
        // Role inlining runs with filtering off too, so the skip has to hold on that path as well: aborting here
        // would leave the valid group behind it as a div, which DOCX puts on its own line.
        String html = """
                <span id="polarion_editor_field=linkedWorkItems">
                  <div style="display:inline-block;"><span>is related to</span></div>
                  ; <span title="EL-2"><a class="polarion-Hyperlink" href="#EL-2">EL-2</a></span><br/>
                  <div style="display:inline-block;"><span>has parent</span></div>
                  : <span title="EL-3"><a class="polarion-Hyperlink" href="#EL-3">EL-3</a></span>
                </span>
                """;

        Document document = JSoupUtils.parseHtml(processor.processHtmlForExport(html, getExportParams(), Collections.emptyList()));

        assertEquals(1, document.select("span[style*=inline-block]").size(), "the group after the unrecognized one must be inlined");
        assertEquals(1, document.select("div[style*=inline-block]").size(), "the unrecognized group must be left alone");
    }

    @Test
    void anchorlessElementWithoutIconIsNotRecognizedTest() {
        // Polarion renders a deleted WorkItem as an icon plus its id. Text alone is not that form, and recognizing it
        // would hand arbitrary markup to removeAll().
        String html = """
                <span id="polarion_editor_field=linkedWorkItems">
                  <div style="display:inline-block;"><span>duplicates</span></div>
                  : <span title="EL-2">some other markup</span>
                </span>
                """;

        Document document = JSoupUtils.parseHtml(html);
        processor.filterNonTabularLinkedWorkItems(document, List.of("has parent"));

        assertTrue(document.html().contains("duplicates"), "an unexpected structure must be left in place, not removed");
    }

    @Test
    void roleAndColonWithNothingAfterIsNotRecognizedTest() {
        // A truncated field: the colon is the last node, so there is no element at all to inspect after it.
        String html = """
                <span id="polarion_editor_field=linkedWorkItems">
                  <div style="display:inline-block;"><span>duplicates</span></div>
                  :
                </span>
                """;

        Document document = JSoupUtils.parseHtml(html);
        processor.filterNonTabularLinkedWorkItems(document, List.of("has parent"));

        assertTrue(document.html().contains("duplicates"), "an incomplete group must be left in place, not removed");
    }

    @Test
    @SneakyThrows
    void selectLinkedWorkItemTypesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/linkedWorkItemsAfterProcessing.html")) {

            String invalidHtml = new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8);

            ExportParams exportParams = getExportParams();
            exportParams.setLinkedWorkitemRoles(List.of("has parent"));

            List<String> selectedRoleEnumValues = Arrays.asList("has parent", "is parent of");

            // Spaces and new lines are removed to exclude difference in space characters
            String fixedHtml = processor.processHtmlForExport(invalidHtml, exportParams, selectedRoleEnumValues);
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void malformedLinkedWorkItemTypesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/malformedLinkedWorkItemsBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/malformedLinkedWorkItemsAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            List<String> selectedRoleEnumValues = Arrays.asList("has parent", "is parent of");

            processor.filterNonTabularLinkedWorkItems(document, selectedRoleEnumValues);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void nothingToReplaceTest() {
        String html = "<div></div>";
        String result = processor.replaceResourcesAsBase64Encoded(html);
        assertEquals("<div></div>", result);
    }

    @Test
    @SneakyThrows
    void replaceImagesAsBase64EncodedTest() {
        String html = "<div><img id=\"image\" src=\"http://localhost/some-path/img.png\"/></div>";
        when(fileResourceProvider.getResourceAsBase64String(any())).thenReturn("base64Data");
        String result = processor.replaceResourcesAsBase64Encoded(html);
        assertEquals("<div><img id=\"image\" src=\"base64Data\"/></div>", result);
    }

    @Test
    @SneakyThrows
    void replaceForbiddenImageWithPlaceholderTest() {
        String url = "http://169.254.169.254/latest/meta-data/";
        String html = "<div><img id=\"image\" src=\"" + url + "\"/></div>";
        when(fileResourceProvider.isForbidden(url)).thenReturn(true);
        String result = processor.replaceResourcesAsBase64Encoded(html);
        assertEquals("<div><img id=\"image\" src=\"" + MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER + "\"/></div>", result);
    }

    @Test
    @SneakyThrows
    void replaceNotInlinedAbsoluteUrlWithPlaceholderTest() {
        // the resolver refused the resource, for instance by its content type: the url must not survive
        String html = "<div><img id=\"image\" src=\"http://example.com/img.png\"/></div>";
        when(fileResourceProvider.getResourceAsBase64String(any())).thenReturn(null);
        String result = processor.replaceResourcesAsBase64Encoded(html);
        assertEquals("<div><img id=\"image\" src=\"" + MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER + "\"/></div>", result);
    }

    @Test
    @SneakyThrows
    void keepNotInlinedRelativeUrlsTest() {
        // a relative url and an SVG fragment cannot be loaded by the conversion service, leave them alone
        String html = "<div style=\"fill: url(#gradient)\"><img id=\"image\" src=\"images/local.png\"/></div>";
        when(fileResourceProvider.getResourceAsBase64String(any())).thenReturn(null);
        assertEquals(html, processor.replaceResourcesAsBase64Encoded(html));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "@import \"URL\";",
            "@import \"URL\" screen and (min-width:1px);",   // a media condition must not save the at-rule
            "@import url(\"URL\") print;",                    // the url() form goes as a whole too
            "@import/*sneaky*/\"URL\";",                      // CSS allows a comment between the at-keyword and its target
            "@import\"URL\";",                                // and it allows no separator at all
            "@import url(/*sneaky*/\"URL\");",                 // a comment inside url() too
            "@import url( \"URL\" /*sneaky*/ );",
            "@import \"http\\3a //169.254.169.254/latest/meta-data/\";",  // a css escape hides the scheme
            "@import url(/* ) */\"URL\");",                    // a ')' inside a comment used to cut the match
            "@import/* ; */\"URL\";",                          // and a ';' inside one
            "@\\69mport \"URL\";",                              // an escaped at-keyword
            "@\\69mport \\75rl(\"URL\");"                        // an escaped at-keyword and function
    })
    @SneakyThrows
    void dropAbsoluteCssImportTest(String atRule) {
        String html = "<style>" + atRule.replace("URL", "http://169.254.169.254/latest/meta-data/") + " body { color: red; }</style>";

        // either the at-rule goes, or the whole stylesheet does when nothing could read it
        assertFalse(processor.replaceResourcesAsBase64Encoded(html).contains("169.254.169.254"));
    }


    @Test
    @SneakyThrows
    void replaceForbiddenNetworkPathReferenceTest() {
        String html = "<style>body { background: url(//169.254.169.254/latest/meta-data/); }</style>";
        when(fileResourceProvider.isForbidden("//169.254.169.254/latest/meta-data/")).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains(MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER));
    }



    @ParameterizedTest
    @ValueSource(strings = {
            "url(/*sneaky*/\"ADDRESS\")",
            "url(/* ) */\"ADDRESS\")",
            "url(\"ADDRESS\" /*sneaky*/)",
            "\\75rl(\"ADDRESS\")"
    })
    @SneakyThrows
    void keepAForbiddenCssUrlOutOfTheDocumentTest(String value) {
        String address = "http://169.254.169.254/latest/meta-data/";
        String html = "<style>body { background: " + value.replace("ADDRESS", address) + "; }</style>";
        lenient().when(fileResourceProvider.isForbidden(address)).thenReturn(true);

        assertFalse(processor.replaceResourcesAsBase64Encoded(html).contains("169.254.169.254"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "style=\"background: url(ADDRESS)\"",
            "style = \"background: url(ADDRESS)\"",
            "style='background: url(ADDRESS)'",
            "style=background:url(ADDRESS)"
    })
    @SneakyThrows
    void keepAForbiddenUrlOutOfEveryFormOfAStyleAttributeTest(String attribute) {
        String address = "http://169.254.169.254/latest/meta-data/";
        String html = "<div " + attribute.replace("ADDRESS", address) + "></div>";
        lenient().when(fileResourceProvider.isForbidden(address)).thenReturn(true);

        assertFalse(processor.replaceResourcesAsBase64Encoded(html).contains("169.254.169.254"));
    }

    @Test
    @SneakyThrows
    void inlineAnImageWrittenWithWhitespaceAroundItsUrlTest() {
        String url = "//cdn.example/image.png";
        String html = "<div><img src=\" " + url + " \"/></div>";
        when(fileResourceProvider.getResourceAsBase64String(url)).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains("data:image/png;base64,AAAA"));
        assertFalse(result.contains(MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER));
    }

    @Test
    @SneakyThrows
    void inlineARelativeCssUrlTest() {
        // a stylesheet whose urls are all relative is inlined as well, it names no address to check
        String html = "<style>body { background: url(images/logo.png); }</style>";
        when(fileResourceProvider.getResourceAsBase64String("images/logo.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains("url(data:image/png;base64,AAAA)"));
    }

    @Test
    @SneakyThrows
    void keepAStyleAttributeUsableAfterInliningTest() {
        // a quote around the value would end the attribute early, so the data url goes in bare
        String html = "<div style=\"background: url(images/logo.png)\"></div>";
        when(fileResourceProvider.getResourceAsBase64String("images/logo.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertEquals("<div style=\"background: url(data:image/png;base64,AAAA)\"></div>", result);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // pandoc-service loads the src of an image and of a frame, weasyprint-service the src of an
            // image, the data of an object and the src of an embed. The image of an inline svg is
            // rewritten as well, a data url being a valid href there
            "<img src=\"http://169.254.169.254/latest/meta-data/\">",
            "<object data=\"http://169.254.169.254/latest/meta-data/\"></object>",
            "<embed src=\"http://169.254.169.254/latest/meta-data/\">",
            "<iframe src=\"http://169.254.169.254/latest/meta-data/\"></iframe>",
            "<svg><image href=\"http://169.254.169.254/latest/meta-data/\"/></svg>",
            "<svg><image xlink:href=\"http://169.254.169.254/latest/meta-data/\"/></svg>"
    })
    @SneakyThrows
    void blockAnAddressInEveryAttributeAConverterReadsTest(String html) {
        when(fileResourceProvider.isForbidden("http://169.254.169.254/latest/meta-data/")).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains("data:image/png;base64,"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    @SneakyThrows
    void readAUrlAtItsPositionWhateverEndsTheLineBeforeItTest(String lineBreak) {
        // the parser ends a line on a carriage return as well, so the positions it reports are counted
        // that way here too, and a rewrite lands where the url stands and nowhere else
        String html = "<style>a { color: red }" + lineBreak + "b { background: url(images/logo.png) }</style>";
        when(fileResourceProvider.getResourceAsBase64String("images/logo.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertEquals("<style>a { color: red }" + lineBreak + "b { background: url(data:image/png;base64,AAAA) }</style>", result);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // pandoc-service reads a file url and an absolute path out of its own container, and
            // weasyprint-service reads a file url through an import: neither may stay in the markup
            "<img src=\"file:///etc/hostname\">",
            "<img src=\"/etc/hostname\">",
            "<div style=\"background: url(file:///etc/hostname)\"></div>",
            "<style>a { background: url(file:///etc/hostname) }</style>"
    })
    @SneakyThrows
    void replaceAUrlAConverterWouldReadElsewhereTest(String html) {
        // nothing here can be loaded by the extension, which is exactly why it must not stay
        when(fileResourceProvider.getResourceAsBase64String(anyString())).thenReturn(null);

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("/etc/hostname"));
    }

    @Test
    @SneakyThrows
    void dropAnImportOfAFileUrlTest() {
        // an at-rule is never inlined, so its target is removed whatever the provider would answer
        String result = processor.replaceResourcesAsBase64Encoded(
                "<style>@import \"file:///etc/hostname\"; a { color: red }</style>");

        assertFalse(result.contains("/etc/hostname"));
    }

    @Test
    @SneakyThrows
    void readAUrlOfATabIndentedDeclarationTest() {
        // the parser counts a tab as one column here, so its columns are the offsets of the text
        String html = "<style>a {\n\tbackground: url(images/logo.png);\n}</style>";
        when(fileResourceProvider.getResourceAsBase64String("images/logo.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertEquals("<style>a {\n\tbackground: url(data:image/png;base64,AAAA);\n}</style>", result);
    }

    @Test
    @SneakyThrows
    void keepAnApostropheOfAStyleAttributeEscapedTest() {
        // the value is written back as markup, so a quote in it may not end the attribute it sits in
        when(fileResourceProvider.getResourceAsBase64String("/a.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(
                "<img style='background:url(/a.png);font-family:&#39; src=http://169.254.169.254/x &#39;' src='/b.png'>");

        assertFalse(result.contains("' src=http://169.254.169.254/x '"));
        assertTrue(result.contains("data:image/png;base64,AAAA"));
    }

    @Test
    @SneakyThrows
    void blockAnEscapedSchemeOfAForbiddenAddressInAStyleAttributeTest() {
        // the gate resolves the escapes, so the decision which follows it reads the same address
        when(fileResourceProvider.isForbidden(anyString())).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(
                "<div style=\"background: url(http\\3a //169.254.169.254/latest/meta-data/)\"></div>");

        assertFalse(result.contains("169.254.169.254"));
    }

    @Test
    @SneakyThrows
    void blockAnAddressWrittenWithHtmlEntitiesInAnAttributeTest() {
        // the renderer reads an attribute after the html parser resolved its entities, and so does this
        when(fileResourceProvider.isForbidden("http://169.254.169.254/latest/meta-data/")).thenReturn(true);

        String style = processor.replaceResourcesAsBase64Encoded(
                "<div style=\"background: url(&quot;http://169.254.169.254/latest/meta-data/&quot;)\"></div>");
        String image = processor.replaceResourcesAsBase64Encoded(
                "<img src=\"&#104;ttp://169.254.169.254/latest/meta-data/\">");

        assertFalse(style.contains("169.254.169.254"));
        assertFalse(image.contains("169.254.169.254"));
        assertTrue(style.contains("data:image/png;base64,"));
        assertTrue(image.contains("data:image/png;base64,"));
    }

    @Test
    @SneakyThrows
    void blockAnEscapedSchemeOfAForbiddenAddressTest() {
        // the parser resolves the escape, so the policy is asked about the address the renderer would read
        String html = "<style>a { background: url(\"http\\3a //169.254.169.254/latest/meta-data/\") }</style>";
        when(fileResourceProvider.isForbidden("http://169.254.169.254/latest/meta-data/")).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains("data:image/png;base64,"));
    }

    @Test
    @SneakyThrows
    void keepAStylesheetHoldingAnUnencodedSvgDataUrlTest() {
        // the payload of such a data url carries quotes and the namespace of SVG, neither is an address
        String html = "<style>body { background: url(\"data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg'/>\"); color: red; }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains("color"));
    }

    /**
     * @return a stylesheet naming an address nothing accounts for, what of it may not survive the export, and
     * whether the address can be replaced where it stands. One written in escapes cannot: the text it is
     * written with is not the address it means, so all of the stylesheet goes, as it did before this pass
     */
    static Stream<Arguments> stylesheetsNamingAnAddressNothingAccountsFor() {
        return Stream.of(
                // a data url token which no url() holds must not hide what stands after it
                Arguments.of("a { --x: data: } @\\69mport \"http://169.254.169.254/latest/meta-data/\";",
                        "169.254.169.254", false),
                // an import inside a media rule is dropped by the parser, and the renderer would read it
                Arguments.of("@media print { @import url(http://169.254.169.254/latest/meta-data/); }",
                        "169.254.169.254", true),
                // the same characters read as a string in one rule, and read by nothing in the next: the
                // string fetches nothing and stays, the at-rule which was read by nothing does not
                Arguments.of("a { content: \"http://169.254.169.254/\" } @\\69mport \"http://169.254.169.254/\";",
                        "mport \"http://169.254.169.254/\"", false)
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // an unbalanced quote makes the parser refuse the whole text, and the renderer still reads it
            "@page { background: url('http://169.254.169.254/x.png) } .marker { color: red }",
            // a url the parser reads as no url of its own used to take every style of the export with it
            ".first { background: url(http://169.254.169.254/x.png?a=(b)) } .marker { color: red }"
    })
    @SneakyThrows
    void keepTheDeclarationsOfAStylesheetWhoseUrlCannotBeReadTest(String css) {
        String result = processor.replaceResourcesAsBase64Encoded("<style>" + css + "</style>");

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains("about:invalid"));
        assertTrue(result.contains(".marker { color: red }"));
    }

    @Test
    @SneakyThrows
    void readAUrlOfAStylesheetStartingWithAByteOrderMarkTest() {
        // the parser reads no byte order mark, so its columns count from the character after it
        String html = "<style>\uFEFFa { background: url(images/logo.png); }</style>";
        when(fileResourceProvider.getResourceAsBase64String("images/logo.png")).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains("url(data:image/png;base64,AAAA)"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // the '//' of a base64 payload reads as a network path reference to a scan which knows no better
            "url('data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAA//8AAAABCAYAAAAfFcSJ')",
            // and the namespace of an inline svg is an address by every measure but the one that counts
            "url(\"data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg'/>\")",
            // and a value may carry one with neither quotes nor a url term around it, where the payload
            // stands behind a ',' and carries whatever it carries, an '@' and an address of its own included
            "data:text/plain,written-by:user@host,see-http://www.w3.org/2000/svg"
    })
    @SneakyThrows
    void keepADataUrlNothingAccountedForTest(String dataUrl) {
        // a data url carries its own content and fetches nothing, and the separators of a css value are the
        // very characters it is built of: reading an address out of what it carries would cut the resource in
        // half. The nested braces are what leaves the declaration unaccounted for, which is where that happens
        String html = "<style>a { { { background: " + dataUrl + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains(dataUrl));
        assertFalse(result.contains("about:invalid"));
        // and the stylesheet is not dropped over what its own resource carries either
        assertTrue(result.contains(".marker { color: red }"));
    }

    /**
     * @return a stylesheet where a data url stands next to something the walk over it could take for the
     * structure around it, and what of the stylesheet may not survive the export. Every row is text which
     * nothing accounts for, where the walk is what decides how far a data url reaches: read one character
     * differently from the way css reads it and the walk steps over an address instead of replacing it
     */
    static Stream<Arguments> stylesheetsWhereADataUrlStandsNextToSomethingElse() {
        return Stream.of(
                // css reads a backslash escape as a character of an ident, so an escaped quote opens no string
                Arguments.of("a { content: \\\" data:text/plain,z ; background: url(http://169.254.169.254/x.png) \" }",
                        "169.254.169.254"),
                // the quote in front of this one closed a value, it opened none
                Arguments.of("a { { { content: \"x\" data:text/plain,y; background: url(http://169.254.169.254/x.png) } } }",
                        "169.254.169.254"),
                // a bare data url ends where css ends the declaration it stands in, so the import behind the
                // ';' is read by this pass rather than stepped over with the value in front of it
                Arguments.of("@page { background: url('http://h/x.png) } a{--x:data:text/plain;@import\"theme.css\"}",
                        "@import")
        );
    }

    @ParameterizedTest
    @MethodSource("stylesheetsWhereADataUrlStandsNextToSomethingElse")
    @SneakyThrows
    void readADataUrlAsFarAsCssReadsItTest(String css, String mustNotSurvive) {
        String result = processor.replaceResourcesAsBase64Encoded("<style>" + css + "</style>");

        assertFalse(result.contains(mustNotSurvive));
    }

    @Test
    @SneakyThrows
    void dropAStylesheetWhoseEscapedImportCannotBePlacedTest() {
        // an at-rule is never embedded, so a relative import is read by the conversion service from its own
        // base. Written in escapes it names no place in the text to replace, which leaves dropping it
        String html = "<style>@\\69mport \"theme.css\"; .marker { color: red } @media (min-width: 0) {</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("theme.css"));
        assertFalse(result.contains(".marker"));
    }

    @Test
    @SneakyThrows
    void nameTheStylesheetRatherThanQuoteItWhenAllOfItIsDroppedTest() {
        // the url of a blocked resource is read as an address by the header which reports it
        ExportContext.clear();
        String html = "<style>@\\69mport \"theme.css\"; a { color: red } @media (min-width: 0) {</style>";

        processor.replaceResourcesAsBase64Encoded(html);

        assertEquals(List.of("<inline stylesheet>"),
                ExportContext.getBlockedResources().stream().map(ExportContext.BlockedResource::url).toList());
        assertTrue(ExportContext.getBlockedResources().get(0).reason().contains("it begins with"));
        ExportContext.clear();
    }

    @Test
    @SneakyThrows
    void readAHexEscapeClosedByACarriageReturnAndLineFeedTest() {
        // css closes the digits of an escape with one whitespace, and the two characters of a line break are
        // one: reading the return alone leaves the feed to end the term in the middle of the resource
        String dataUrl = "url(data:text/plain,a\\20\r\nb//c)";
        String html = "<style>a { { { background: " + dataUrl + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains(dataUrl), result);
        assertFalse(result.contains("about:invalid"));
    }

    @Test
    @SneakyThrows
    void readOnlyAnAsciiDigitAsADigitOfAnEscapeTest() {
        // css writes an escape with ascii hex digits and no other, so a digit of another script escapes
        // itself: read as a digit it would eat the space which ends the term and the address behind it
        String html = "<style>a { { { background: url(data:text/plain,x\\\u0663 http://169.254.169.254/x.png)"
                + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"), result);
    }

    @Test
    @SneakyThrows
    void readAHexEscapeOfAUrlTermToItsEndTest() {
        // a hex escape is a backslash, up to six hex digits and the one space which closes them: reading two
        // characters of it leaves the digits as text and ends the term at that space
        String dataUrl = "url(data:text/plain,a\\20 b//c)";
        String html = "<style>a { { { background: " + dataUrl + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains(dataUrl), result);
        assertFalse(result.contains("about:invalid"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // css keeps an escaped space inside a url token, so the payload behind it belongs to the resource
            "url(data:image/svg+xml,<svg\\ xmlns='http://www.w3.org/2000/svg'/>)",
            // a hex escape is a backslash, up to six hex digits and the one space which closes them
            "url(data:text/plain,a\\20 b//c)",
            // and the two characters of a line break are that one whitespace, not two
            "url(data:text/plain,a\\20\r\nb//c)"
    })
    @SneakyThrows
    void readAUrlTermToTheEndCssGivesItTest(String dataUrl) {
        // every one of these ends the term where css ends it, which is behind the payload: ending it earlier
        // would leave what the resource carries to be read as a stylesheet of its own
        String html = "<style>a { { { background: " + dataUrl + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains(dataUrl), result);
        assertFalse(result.contains("about:invalid"));
    }

    @Test
    @SneakyThrows
    void readADataUrlOfATermWhichIsNeverClosedAsBareTest() {
        // the term around it is never closed, so reading the data url to the end of the text would step over
        // the address behind it and hand it to the conversion service as it stands
        String html = "<style>a { { { background: url(data:text/plain,x ; background: url(http://169.254.169.254/x.png)"
                + " } } } .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains(".marker { color: red }"));
    }

    @Test
    @SneakyThrows
    void readAnAddressBehindACharacterWhichLowercasesIntoTwoTest() {
        // 'I' with a dot above lowercases into two characters, so a text lowercased as a whole is no longer
        // as long as the stylesheet it was read from, and every position past it names the wrong character
        String html = "<style>a { { { content: \"\u0130stanbul\"; background: url(http://169.254.169.254/x.png) } } }"
                + " .marker { color: red }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        // the address is replaced where it stands, not one character beside it
        assertTrue(result.contains("url(about:invalid)"), result);
        assertTrue(result.contains(".marker { color: red }"));
    }

    @Test
    @SneakyThrows
    void nameTheResourcesWhichWereNotEmbeddedTest() {
        ExportContext.clear();
        when(fileResourceProvider.isForbidden("http://169.254.169.254/x.png")).thenReturn(true);

        processor.replaceResourcesAsBase64Encoded("<style>a { background: url(http://169.254.169.254/x.png) }</style>");

        assertEquals(List.of("http://169.254.169.254/x.png"),
                ExportContext.getBlockedResources().stream().map(ExportContext.BlockedResource::url).toList());
        ExportContext.clear();
    }

    @ParameterizedTest
    @MethodSource("stylesheetsNamingAnAddressNothingAccountsFor")
    @SneakyThrows
    void neutralizeAnAddressNothingAccountedForTest(String css, String mustNotSurvive, boolean replaceable) {
        String result = processor.replaceResourcesAsBase64Encoded("<style>" + css + "</style>");

        assertFalse(result.contains(mustNotSurvive));
        // where the address can be replaced the stylesheet stays: dropping it takes away every style with it
        assertEquals(replaceable, result.contains("about:invalid"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "a[href^=\"https://example.com\"] { color: red; }",          // an address in a selector fetches nothing
            "@namespace url(http://www.w3.org/1999/xhtml); a { color: red; }", // nor one in an at-rule prelude
            "a { content: \"https://example.com\"; color: red; }",         // nor one in a string value
            // nor one in a selector nested in a grouping at-rule, the print-stylesheet idiom
            "@media print { a[href^=\"https://example.com\"]::after { color: red; } }",
            // nor one in the prelude of an at-rule nested in another one
            "@media print { @supports (background: url(\"https://example.com/x.png\")) { a { color: red; } } }"
    })
    @SneakyThrows
    void keepAStylesheetWhoseAddressIsNotAResourceTest(String css) {
        String html = "<style>" + css + "</style>";

        assertTrue(processor.replaceResourcesAsBase64Encoded(html).contains("color"));
    }

    @Test
    @SneakyThrows
    void keepTextWhichOnlyLooksLikeAStyleAttributeTest() {
        // neither the text of the document nor the value of another attribute is a style attribute
        String html = "<p>the style = big</p><div title=\"style=background:url(http://169.254.169.254/x)\">t</div>";

        assertEquals(html, processor.replaceResourcesAsBase64Encoded(html));
    }

    @Test
    @SneakyThrows
    void keepACssStringHoldingAnAddressTest() {
        // a string value is text, css fetches nothing from it, so the stylesheet stays usable
        String html = "<style>/* see http://example.com */ body { content: \"https://example.com\"; color: red; }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertTrue(result.contains("https://example.com"));
        assertTrue(result.contains("color"));
    }

    @Test
    @SneakyThrows
    void keepAForbiddenUrlOutOfAStyleAttributeTest() {
        String address = "http://169.254.169.254/latest/meta-data/";
        String html = "<div style=\"background: url(/*sneaky*/'" + address + "')\"></div>";
        lenient().when(fileResourceProvider.isForbidden(address)).thenReturn(true);

        assertFalse(processor.replaceResourcesAsBase64Encoded(html).contains("169.254.169.254"));
    }

    @Test
    @SneakyThrows
    void keepsCommentLikeCharactersInsideAUrlTest() {
        // '/*' and '*/' are legal inside a path, only a leading or a trailing comment is stripped
        String url = "http://example.com/a/*b*/c.png";
        String html = "<style>body { background: url(\"" + url + "\"); }</style>";
        when(fileResourceProvider.getResourceAsBase64String(url)).thenReturn("data:image/png;base64,AAAA");

        String result = processor.replaceResourcesAsBase64Encoded(html);

        // the parser hands over the url as it stands, '/*' and '*/' in a path are part of it
        verify(fileResourceProvider).getResourceAsBase64String(url);
        assertTrue(result.contains("data:image/png;base64,AAAA"));
    }

    @Test
    @SneakyThrows
    void replaceForbiddenImageWrittenInUppercaseTest() {
        // the base64 pass always runs on JSoup output, which lowercases the tag and quotes the attribute
        String url = "http://169.254.169.254/latest/meta-data/";
        String normalized = JSoupUtils.parseHtml("<div><IMG SRC=" + url + "></div>").body().html();
        when(fileResourceProvider.isForbidden(url)).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(normalized);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains(MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER));
    }

    @Test
    @SneakyThrows
    void dropExternalCssImportEvenWhenAllowedTest() {
        // the at-rule is never inlined, so pandoc would load it itself, unchecked
        String html = "<style>@import \"http://example.com/theme.css\" screen; body { color: red; }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("theme.css"));
        assertTrue(result.contains("color"));
    }

    @Test
    @SneakyThrows
    void dropRelativeCssImportTest() {
        // an at-rule is never embedded, so its target is read by pandoc-service itself, from wherever that
        // service resolves it: that is not where the stylesheet names it, and nothing here vetted it
        String html = "<style>@import \"theme.css\"; body { color: red; }</style>";

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("theme.css"));
        assertTrue(result.contains("color: red"));
    }

    @Test
    @SneakyThrows
    void replaceUppercaseCssUrlTest() {
        String html = "<style>body { background: URL(http://169.254.169.254/latest/meta-data/); }</style>";
        lenient().when(fileResourceProvider.isForbidden("http://169.254.169.254/latest/meta-data/")).thenReturn(true);

        String result = processor.replaceResourcesAsBase64Encoded(html);

        assertFalse(result.contains("169.254.169.254"));
        assertTrue(result.contains(MediaUtils.BLOCKED_RESOURCE_PLACEHOLDER));
    }

    @Test
    @SneakyThrows
    void replaceSvgImagesAsBase64EncodedTest() {
        String html = "<div><img id=\"image1\" src=\"http://localhost/some-path/img1.svg\"/> <img id='image2' src='http://localhost/some-path/img2.svg'/> <img id='image1' src='http://localhost/some-path/img1.svg'/></div>";
        byte[] imgBytes;
        try (InputStream is = new ByteArrayInputStream("<?xml version=\"1.0\" encoding=\"UTF-8\"?><svg xmlns=\"http://www.w3.org/2000/svg\"><switch><g requiredFeatures=\"http://www.w3.org/TR/SVG11/feature#Extensibility\"/></switch></svg>".getBytes(StandardCharsets.UTF_8))) {
            imgBytes = is.readAllBytes();
        }
        when(fileResourceProvider.getResourceAsBytes(any())).thenReturn(imgBytes);
        when(fileResourceProvider.getResourceAsBase64String(any())).thenCallRealMethod();
        String result = processor.replaceResourcesAsBase64Encoded(html);
        String base64SvgImage = Base64.getEncoder().encodeToString("<?xml version=\"1.0\" encoding=\"UTF-8\"?><svg xmlns=\"http://www.w3.org/2000/svg\"><switch><g requiredFeatures=\"http://www.w3.org/TR/SVG11/feature#Extensibility\"/></switch></svg>".getBytes(StandardCharsets.UTF_8));
        String expected = "<div><img id=\"image1\" src=\"data:image/svg+xml;base64," + base64SvgImage + "\"/> " +
                "<img id='image2' src='data:image/svg+xml;base64," + base64SvgImage + "'/> " +
                "<img id='image1' src='data:image/svg+xml;base64," + base64SvgImage + "'/></div>";
        assertEquals(expected, result);
    }

    @Test
    @SneakyThrows
    void processHtmlForExportTestCutEmptyWorkItemAttributesDisabled() {
        try (InputStream isHtml = this.getClass().getResourceAsStream("/emptyWIAttributesBeforeProcessing.html")) {

            String html = new String(isHtml.readAllBytes(), StandardCharsets.UTF_8);

            HtmlProcessor spyHtmlProcessor = spy(processor);
            ExportParams exportParams = getExportParams();
            // to avoid changing input html and check with regular equals
            doNothing().when(spyHtmlProcessor).adjustCellWidth(any());
            doNothing().when(spyHtmlProcessor).applyBoldStyles(any());
            doNothing().when(spyHtmlProcessor).adjustStyles(any());
            doNothing().when(spyHtmlProcessor).alignIcons(any());
            doNothing().when(spyHtmlProcessor).keepEnumValuesOnOneLine(any());
            exportParams.setCutEmptyChapters(false);
            exportParams.setCutEmptyWIAttributes(false); // this test asserts the input is left unchanged, so disable WI-attribute cutting (defaults to true)

            // Spaces, new lines & nbsp symbols are removed to exclude difference in space characters
            String result = spyHtmlProcessor.processHtmlForExport(html, exportParams, List.of());
            assertEquals(TestStringUtils.removeNonsensicalSymbols(html.replaceAll("&nbsp;|\u00A0", " ")), TestStringUtils.removeNonsensicalSymbols(result));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "<h1>First level heading</h1>, <div data-custom-style=\"Title\">First level heading</div>",
            "<h1>Title</h1><h2>Chapter</h2><h1>Another title</h1>, <div data-custom-style=\"Title\">Title</div><h1 style=\"font-weight:bold;\">Chapter</h1><div data-custom-style=\"Title\">Another title</div>",
            "<h2>Second level heading</h2>, <h1 style=\"font-weight:bold;\">Second level heading</h1>",
            "<h3>Third level heading</h3>, <h2 style=\"font-weight:bold;\">Third level heading</h2>"
    })
    void adjustHeadingForExportTest(String inputHtml, String expectedHtml) {
        String result = processor.processHtmlForExport(inputHtml, getExportParams(), List.of());
        assertEquals(expectedHtml, result);
    }

    @Test
    void replaceDollars() {
        String html = "<div>100$</div>";
        String result = processor.processHtmlForExport(html, getExportParams(), List.of());
        assertEquals("<div>100&dollar;</div>", result);
    }

    @Test
    @SneakyThrows
    void cutExtraNbspTest() {
        try (InputStream initialHtml = this.getClass().getResourceAsStream("/extraNbspBeforeProcessing.html");
             InputStream resultHtml = this.getClass().getResourceAsStream("/extraNbspAfterProcessing.html")) {

            String initialHtmlString = new String(initialHtml.readAllBytes(), StandardCharsets.UTF_8);

            String fixedHtml = processor.cutExtraNbsp(initialHtmlString);
            String expectedHtml = new String(resultHtml.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(TestStringUtils.removeNonsensicalSymbols(expectedHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void tableOfContent() {
        try (
                InputStream isInitialHtml = this.getClass().getResourceAsStream("/tableOfContentBeforeProcessing.html");
                InputStream isExpectedHtml = this.getClass().getResourceAsStream("/tableOfContentAfterProcessing.html")
        ) {
            String initialHtml = new String(isInitialHtml.readAllBytes(), StandardCharsets.UTF_8);
            String expectedHtml = new String(isExpectedHtml.readAllBytes(), StandardCharsets.UTF_8);


            Document document = JSoupUtils.parseHtml(initialHtml);

            processor.addTableOfContent(document);
            String processedHtml = document.body().html();

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(expectedHtml), TestStringUtils.removeNonsensicalSymbols(processedHtml));
        }
    }

    @Test
    void tableOfContentDropsTheLineBreakBehindIt() {
        // Polarion writes a line break behind the table of contents, which becomes an empty paragraph the
        // editor does not show and which the tables of figures and of tables do not carry; #399.
        Document document = JSoupUtils.parseHtml("""
                <pd4ml:toc numlen="4"></pd4ml:toc><br/><p id="after">text<br/>and more</p>""");

        processor.addTableOfContent(document);

        String html = document.body().html();
        assertTrue(html.contains("TOC_PLACEHOLDER</p><p id=\"after\">"), html);
        // and a line break which belongs to the content stays
        assertEquals(1, document.select("p#after br").size(), html);
    }

    @Test
    @SneakyThrows
    void tableOfTablesTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/tableOfTablesBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/tableOfTablesAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.addTableOfFigures(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void tableOfFiguresTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/tableOfFiguresBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/tableOfFiguresAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.addTableOfFigures(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    @SneakyThrows
    void replaceTableOfTablesAndTableOfFiguresTest() {
        try (InputStream isInvalidHtml = this.getClass().getResourceAsStream("/tableOfTablesAndTableOfFiguresBeforeProcessing.html");
             InputStream isValidHtml = this.getClass().getResourceAsStream("/tableOfTablesAndTableOfFiguresAfterProcessing.html")) {

            Document document = JSoupUtils.parseHtml(new String(isInvalidHtml.readAllBytes(), StandardCharsets.UTF_8));

            processor.addTableOfFigures(document);
            String fixedHtml = document.body().html();
            String validHtml = new String(isValidHtml.readAllBytes(), StandardCharsets.UTF_8);

            // Spaces and new lines are removed to exclude difference in space characters
            assertEquals(TestStringUtils.removeNonsensicalSymbols(validHtml), TestStringUtils.removeNonsensicalSymbols(fixedHtml));
        }
    }

    @Test
    void richTextCommentStaysInsideCommentTest() {
        String commentText = CommentTextRenderer.toInlineHtml("<p>First</p><ol><li>111</li><li>222</li></ol><ul><li>aaaa</li></ul>");
        String initialHtml = "<p>[span class=comment level-0][span class=meta][span class=date]2026-10-13 09:27[/span][span class=author]System Administrator[/span][/span]"
                + "[span class=text]" + commentText + "[/span][/span] Advanced:</p><p>Next</p>";

        Document document = Jsoup.parse(processor.processComments(initialHtml));

        Elements paragraphs = document.body().children();
        assertEquals(2, paragraphs.size());
        assertEquals("p", paragraphs.get(0).normalName());
        Element commentStart = paragraphs.get(0).selectFirst("span.comment-start");
        assertNotNull(commentStart);
        assertEquals(List.of("First", "1. 111", "2. 222", "\u2022 aaaa"), commentStart.textNodes().stream().map(textNode -> textNode.text().strip()).toList());
        assertEquals(3, commentStart.select("br").size());
        assertEquals("2026-10-13 09:27", commentStart.attr("date"));
        assertEquals("Advanced:", paragraphs.get(0).ownText());
        assertEquals("Next", paragraphs.get(1).text());
    }

    @Test
    void commentsTest() {
        String initialHtml = """
                    <html>
                        <head></head>
                        <body>
                            <span class='comment level-0'>
                                <span class='meta'>
                                    <span class='date'>2023-06-01 09:14</span>
                                    <span class='author'>System Administrator</span>
                                </span>
                                <span class='text'>A comment</span>
                            </span>
                            <span class='comment level-1'>
                                <span class='meta'>
                                    <span class='date'>2023-06-02 14:53</span>
                                    <span class='author'>System Administrator</span>
                                </span>
                                <span class='text'>Another comment</span>
                            </span>
                        </body>
                    </html>
                """;
        String processedHtml = processor.processComments(initialHtml);

        String expectedHtml = """
                    <html>
                        <head></head>
                        <body>
                            <span class="comment-start" id="0" author="System Administrator" date="2023-06-0109:14">A comment</span><span class="comment-end" id="0"></span>
                            <span class="comment-start" id="1" author="System Administrator" date="2023-06-0214:53">Another comment</span><span class="comment-end" id="1"></span>
                        </body>
                    </html>
                """;

        assertEquals(TestStringUtils.removeNonsensicalSymbols(expectedHtml), TestStringUtils.removeNonsensicalSymbols(processedHtml.replace(" ", "")));
    }

    @Test
    void replaceRelativeLinkTest() {
        String baseUrl = "http://example.com/base/";
        System.setProperty(PolarionProperties.BASE_URL, baseUrl);
        try {
            String html = "<a href=\"page.html\">Page</a>";
            Document document = JSoupUtils.parseHtml(html);
            processor.replaceLinks(document);
            String result = document.body().html();
            assertTrue(result.contains("href=\"http://example.com/base/page.html\""));
        } finally {
            System.setProperty(PolarionProperties.BASE_URL, "");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "<a href=\"https://external.com/page\">External</a>",
            "<a href=\"mailto:someone@example.com\">Email</a>",
            "<a href=\"#dlecaption_123\">Caption</a>"
    })
    void ignoreNonRelativeLinksTest(String html) {
        Document document = JSoupUtils.parseHtml(html);
        processor.replaceLinks(document);
        String result = document.body().html();
        assertEquals(html, result);
    }

    @Test
    void malformedHrefIsSafeTest() {
        String baseUrl = "http://example.com/base/";
        System.setProperty(PolarionProperties.BASE_URL, baseUrl);
        try {
            String html = "<a href=\"..//page\">Broken path</a>";
            Document document = JSoupUtils.parseHtml(html);
            processor.replaceLinks(document);
            String result = document.body().html();
            assertTrue(result.contains("http://example.com/page"));
        } finally {
            System.setProperty(PolarionProperties.BASE_URL, "");
        }
    }

    @Test
    void testIsRelativeLink() {
        assertTrue(processor.isRelativeLink("about.html"));
        assertFalse(processor.isRelativeLink("http://foo.com"));
        assertFalse(processor.isRelativeLink("mailto:someone"));
        assertFalse(processor.isRelativeLink("#section1"));
    }

    @ParameterizedTest
    @CsvSource({
            "http://example.com/base/, foo/bar.html, http://example.com/base/foo/bar.html",
            "http://example.com, /polarion/#/project/MyProject/wiki/Common/My Document Title, http://example.com/polarion/#/project/MyProject/wiki/Common/My%20Document%20Title",
            "http://example.com, /path/to/page?query=value, http://example.com/path/to/page?query=value"
    })
    void testResolveUrl(String baseUrl, String relativeUrl, String expectedUrl) {
        String result = processor.resolveUrl(baseUrl, relativeUrl);
        assertEquals(expectedUrl, result);
    }

    @Test
    void testResolveUrlWithInvalidBaseUrlReturnsOriginal() {
        // Invalid base URL with unescaped characters triggers URISyntaxException
        String invalidBaseUrl = "http://example.com/path with spaces/";
        String relativeUrl = "page.html";
        String result = processor.resolveUrl(invalidBaseUrl, relativeUrl);
        // When URISyntaxException is caught, the original relativeUrl is returned
        assertEquals(relativeUrl, result);
    }

    @Test
    void processHtmlForExportWithRemovalSelectorTest() {
        String html = "<html><body><div class='remove-me'>Should be removed</div><div class='keep-me'>Should be kept</div></body></html>";
        ExportParams exportParams = getExportParams();
        exportParams.setRemovalSelector(".remove-me");

        String result = processor.processHtmlForExport(html, exportParams, List.of());

        assertFalse(result.contains("Should be removed"));
        assertTrue(result.contains("Should be kept"));
    }

    @Test
    void clearSelectorsRemovesMatchingElementsTest() {
        String html = "<html><body><div class='foo'>Content 1</div><div class='bar'>Content 2</div><div class='foo'>Content 3</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".foo");
        String result = document.html();
        assertFalse(result.contains("Content 1"));
        assertFalse(result.contains("Content 3"));
        assertTrue(result.contains("Content 2"));
    }

    @Test
    void clearSelectorsRemovesElementsByIdTest() {
        String html = "<html><body><div id='remove-me'>Should be removed</div><div id='keep-me'>Should be kept</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, "#remove-me");
        String result = document.html();
        assertFalse(result.contains("Should be removed"));
        assertTrue(result.contains("Should be kept"));
    }

    @Test
    void clearSelectorsRemovesMultipleElementsTest() {
        String html = "<html><body><span class='test'>A</span><span class='test'>B</span><span class='test'>C</span></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".test");
        String result = document.html();
        assertFalse(result.contains(">A<"));
        assertFalse(result.contains(">B<"));
        assertFalse(result.contains(">C<"));
    }

    @Test
    void clearSelectorsWithComplexSelectorTest() {
        String html = "<html><body><div class='container'><p class='text'>Remove this</p><p>Keep this</p></div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, "div.container p.text");
        String result = document.html();
        assertFalse(result.contains("Remove this"));
        assertTrue(result.contains("Keep this"));
    }

    @Test
    void clearSelectorsWithNoMatchesTest() {
        String html = "<html><body><div>Content</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".non-existent");
        String result = document.html();
        assertTrue(result.contains("Content"));
    }

    @Test
    void clearSelectorsRemovesNestedElementsTest() {
        String html = "<html><body><div class='outer'><div class='inner'>Nested content</div></div><div>Other content</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".outer");
        String result = document.html();
        assertFalse(result.contains("Nested content"));
        assertTrue(result.contains("Other content"));
    }

    @Test
    void clearSelectorsWithAttributeSelectorTest() {
        String html = "<html><body><a href='http://example.com'>Link 1</a><a href='http://other.com'>Link 2</a></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, "a[href='http://example.com']");
        String result = document.html();
        assertFalse(result.contains("Link 1"));
        assertTrue(result.contains("Link 2"));
    }

    @Test
    void clearSelectorsPreservesDocumentStructureTest() {
        String html = "<html><head><title>Test</title></head><body><div class='remove'>Text</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".remove");
        String result = document.html();
        assertTrue(result.contains("<html"));
        assertTrue(result.contains("<head"));
        assertTrue(result.contains("<title>Test</title>"));
        assertFalse(result.contains("class=\"remove\""));
    }

    @Test
    void clearSelectorsWithMultipleSelectorsCombinedTest() {
        String html = "<html><body><div class='foo'>Remove 1</div><span id='bar'>Remove 2</span><p class='baz'>Remove 3</p><div>Keep this</div></body></html>";
        Document document = JSoupUtils.parseHtml(html);
        processor.clearSelectors(document, ".foo, #bar, .baz");
        String result = document.body().html();
        assertFalse(result.contains("Remove 1"));
        assertFalse(result.contains("Remove 2"));
        assertFalse(result.contains("Remove 3"));
        assertTrue(result.contains("Keep this"));
    }

    @Test
    void fixTableHeadRowspanSimpleTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th rowspan="3">Column 1</th>
                            <th rowspan="2">Column 2</th>
                            <th>Column 3</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr>
                            <td>Data 1</td>
                            <td>Data 2</td>
                        </tr>
                        <tr>
                            <td>Data 3</td>
                            <td>Data 4</td>
                        </tr>
                        <tr>
                            <td>Data 5</td>
                            <td>Data 6</td>
                        </tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // After fixing: thead should have 3 rows (1 original + 2 moved from tbody)
        assertEquals(3, document.select("thead tr").size());
        // tbody should have 1 row left
        assertEquals(1, document.select("tbody tr").size());
    }

    @Test
    void fixTableHeadRowspanNoRowspanTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th>Column 1</th>
                            <th>Column 2</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr>
                            <td>Data 1</td>
                            <td>Data 2</td>
                        </tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // Should remain unchanged
        assertEquals(1, document.select("thead tr").size());
        assertEquals(1, document.select("tbody tr").size());
    }

    @Test
    void fixTableHeadRowspanNoTheadTest() {
        String html = """
                <table>
                    <tbody>
                        <tr>
                            <td rowspan="2">Data 1</td>
                            <td>Data 2</td>
                        </tr>
                        <tr>
                            <td>Data 3</td>
                        </tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // Should remain unchanged (no thead)
        assertEquals(0, document.select("thead").size());
        assertEquals(2, document.select("tbody tr").size());
    }

    @Test
    void fixTableHeadRowspanWithColspanTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th rowspan="2" colspan="2">Header 1</th>
                            <th>Header 2</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr>
                            <td>Data 1</td>
                            <td>Data 2</td>
                        </tr>
                        <tr>
                            <td>Data 3</td>
                            <td>Data 4</td>
                        </tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // After fixing: thead should have 2 rows (1 original + 1 moved from tbody)
        assertEquals(2, document.select("thead tr").size());
        // tbody should have 1 row left
        assertEquals(1, document.select("tbody tr").size());
    }

    @Test
    void fixTableHeadRowspanMultipleTablesTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th rowspan="2">Header 1</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr><td>Data 1</td></tr>
                        <tr><td>Data 2</td></tr>
                    </tbody>
                </table>
                <table>
                    <thead>
                        <tr>
                            <th rowspan="3">Header 2</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr><td>Data 3</td></tr>
                        <tr><td>Data 4</td></tr>
                        <tr><td>Data 5</td></tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // Both tables should be processed
        assertEquals(2, document.select("table").size());
        // First table thead should have 2 rows, tbody should have 1 row
        assertEquals(2, document.select("table").get(0).select("thead tr").size());
        assertEquals(1, document.select("table").get(0).select("tbody tr").size());
        // Second table thead should have 3 rows, tbody should have 1 row
        assertEquals(3, document.select("table").get(1).select("thead tr").size());
        assertEquals(1, document.select("table").get(1).select("tbody tr").size());
    }

    @Test
    void fixTableHeadRowspanNoTbodyTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th rowspan="2">Header 1</th>
                            <th>Header 2</th>
                        </tr>
                    </thead>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // Should remain unchanged (no tbody to move rows from)
        assertEquals(1, document.select("thead tr").size());
    }

    @Test
    void fixTableHeadRowspanInsufficientRowsTest() {
        String html = """
                <table>
                    <thead>
                        <tr>
                            <th rowspan="5">Header 1</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr><td>Data 1</td></tr>
                        <tr><td>Data 2</td></tr>
                    </tbody>
                </table>
                """;

        Document document = Jsoup.parse(html);
        processor.fixTableHeadRowspan(document);

        // Should move only available rows (2 rows) even though rowspan is 5
        assertEquals(3, document.select("thead tr").size()); // 1 original + 2 moved
        assertEquals(0, document.select("tbody tr").size()); // all rows moved
    }

    @Test
    void processHtmlForExportWithGenerationLogShouldRecordTimings() {
        when(localizationSettings.load(any(), any(SettingId.class)))
                .thenReturn(new LocalizationModel(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()));

        String html = "<html><body><h2>Test</h2><p>Content</p></body></html>";
        ExportParams exportParams = getExportParams();
        DocxGenerationLog generationLog = new DocxGenerationLog();

        processor.processHtmlForExport(html, exportParams, Collections.emptyList(), generationLog);

        // Verify that timings were recorded
        List<DocxGenerationLog.TimingEntry> entries = generationLog.getTimingEntries();
        assertFalse(entries.isEmpty(), "Timing entries should be recorded when generationLog is provided");

        // Check that expected stages are recorded
        List<String> stageNames = entries.stream()
                .map(DocxGenerationLog.TimingEntry::stageName)
                .toList();
        assertTrue(stageNames.contains("Parse HTML with JSoup"), "Should record JSoup parsing");
        assertTrue(stageNames.contains("Adjust document headings"), "Should record heading adjustment");
    }

    @Test
    void processHtmlForExportWithoutGenerationLogShouldWork() {
        when(localizationSettings.load(any(), any(SettingId.class)))
                .thenReturn(new LocalizationModel(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap()));

        String html = "<html><body><h2>Test</h2><p>Content</p></body></html>";
        ExportParams exportParams = getExportParams();

        // Should work without throwing when generationLog is null
        String result = processor.processHtmlForExport(html, exportParams, Collections.emptyList(), null);
        assertNotNull(result);
        assertFalse(result.isEmpty());
    }

    private ExportParams getExportParams() {
        return ExportParams.builder()
                .projectId("test_project")
                .language(Language.DE.name())
                .build();
    }

    @Test
    void polarionTocAnchorBecomesTocPlaceholder() {
        String html = "<h1>Table of contents</h1><p><a name=\"polarion-toc\"></a></p><h1>Heading</h1>";

        assertEquals("<h1>Table of contents</h1><pd4ml:toc numlen=\"4\"><br/><h1>Heading</h1>", HtmlProcessor.replacePolarionTocAnchor(html));
    }

    @Test
    void polarionTocAnchorBecomesTocPlaceholderInTheExport() {
        // The Polarion 2612 anchor goes the whole way: placeholder, no extra line break, and the heading behind it
        String html = "<html><body><h1>Table of contents</h1><p><a name=\"polarion-toc\"></a></p><h1 id=\"after\">Heading</h1></body></html>";

        String result = processor.processHtmlForExport(html, getExportParams(), Collections.emptyList());

        String compact = TestStringUtils.removeNonsensicalSymbols(result);
        assertTrue(compact.contains(TestStringUtils.removeNonsensicalSymbols("<p>TOC_PLACEHOLDER</p><div id=\"after\"")), result);
        assertFalse(result.contains("polarion-toc"), result);
        assertFalse(result.contains("pd4ml:toc"), result);
    }
}
