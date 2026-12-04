package ch.sbb.polarion.extension.docx_exporter.util;

import ch.sbb.polarion.extension.docx_exporter.constants.CssProp;
import ch.sbb.polarion.extension.docx_exporter.constants.HtmlTag;
import ch.sbb.polarion.extension.docx_exporter.constants.HtmlTagAttr;
import ch.sbb.polarion.extension.docx_exporter.rest.model.conversion.ExportParams;
import ch.sbb.polarion.extension.docx_exporter.settings.LocalizationSettings;
import ch.sbb.polarion.extension.docx_exporter.util.html.HtmlLinksHelper;
import ch.sbb.polarion.extension.generic.regex.RegexMatcher;
import ch.sbb.polarion.extension.generic.settings.NamedSettings;
import ch.sbb.polarion.extension.generic.settings.SettingId;
import com.helger.css.decl.CSSDeclarationList;
import com.helger.css.reader.CSSReaderDeclarationList;
import com.polarion.alm.shared.util.StringUtils;
import com.polarion.core.boot.PolarionProperties;
import com.polarion.core.config.Configuration;
import com.polarion.core.util.logging.Logger;
import lombok.SneakyThrows;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.VisibleForTesting;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static ch.sbb.polarion.extension.docx_exporter.util.exporter.Constants.*;

@SuppressWarnings("HttpUrlsUsage")
public class HtmlProcessor {

    private static final String SPAN = "span";
    private static final String SPAN_END_TAG = "</span>";
    private static final String COMMENT_END = "[/span]";
    private static final String CLASS = "class";
    private static final String COMMENT_START_CLASS = "comment-start";
    private static final String COMMENT_END_CLASS = "comment-end";
    private static final String META = "meta";
    private static final String AUTHOR = "author";
    private static final String DATE = "date";
    private static final String TEXT = "text";
    private static final String DOLLAR_SIGN = "$";
    private static final String DOLLAR_ENTITY = "&dollar;";
    private static final String EMPTY_FIELD_TITLE = "This field is empty";
    private static final String COMMA_SEPARATOR = ", ";
    private static final Pattern LINKED_WORK_ITEM_REVISION = Pattern.compile("\\s*:\\s*\\d+\\s*");
    private static final String URL_PROJECT_ID_PREFIX = "/polarion/#/project/";
    private static final String URL_WORK_ITEM_ID_PREFIX = "workitem?id=";
    private static final String POLARION_URL_MARKER = "/polarion/#";
    private static final String WIKI_PATH_PREFIX = "wiki/";
    private static final String WORK_ITEM_ID_IN_WIKI_PATH_PREFIX = "?selection=";
    private static final String ROWSPAN_ATTR = "rowspan";
    private static final String RIGHT_ALIGNMENT_MARGIN = "auto 0px auto auto";
    private static final String ANCHORS_WITH_HREF_SELECTOR = "a[href]";
    private static final String OUTLINE_NUMBER_FIELD_ID = "polarion_editor_field=outlineNumber";
    private static final String WORK_ITEM_FIELDS_START_CLASS = "polarion-dle-workitem-fields-start";
    private static final String WORK_ITEM_FIELDS_END_CLASS = "polarion-dle-workitem-fields-end";
    private static final String WORK_ITEM_FIELDS_END_TABLE_CLASS = "polarion-dle-workitem-fields-end-table";
    private static final String WORK_ITEM_FIELDS_END_TABLE_LABEL_CLASS = "polarion-dle-workitem-fields-end-table-label";
    private static final String WORK_ITEM_FIELDS_END_TABLE_VALUE_CLASS = "polarion-dle-workitem-fields-end-table-value";
    private static final String WORK_ITEM_FIELDS_END_TABLE_BORDER_VALUE = "1px solid #CCCCCC";
    private static final String POLARION_ICONS_CLASS = "polarion-Icons";
    private static final String ENUM_OPTION_CLASS = "polarion-JSEnumOption";
    private static final String ICON_GAP = "2px";
    // The Font Awesome Polarion bundles, at the path pdf-exporter's template loads its stylesheet from
    @SuppressWarnings("java:S1075")
    private static final String FONT_AWESOME_SVGS_PATH = "/polarion/ria/fontawesome-6.2.0/svgs/";
    private static final String FONT_AWESOME_SOLID_FOLDER = "solid";
    // The generic fa class is not here: a browser lets an explicit style class win over it, whatever their order
    private static final Map<String, String> FONT_AWESOME_STYLE_FOLDERS = Map.of(
            "fas", FONT_AWESOME_SOLID_FOLDER, "fa-solid", FONT_AWESOME_SOLID_FOLDER,
            "far", "regular", "fa-regular", "regular",
            "fab", "brands", "fa-brands", "brands");
    private static final String FONT_AWESOME_CLASS_PREFIX = "fa-";
    private static final Set<String> FONT_AWESOME_PARENT_COLOR_VALUES = Set.of("inherit", "unset", "currentcolor");
    // Polarion draws these icons at 1.23em of its 13px text, the size of its other 16px icons
    private static final int FONT_AWESOME_ICON_HEIGHT_PX = 16;
    private static final Pattern SVG_VIEW_BOX_PATTERN = Pattern.compile("viewBox=\"[^\\s\"]+\\s+[^\\s\"]+\\s+(\\d+(?:\\.\\d+)?)\\s+(\\d+(?:\\.\\d+)?)\"");
    // A color goes into an attribute of the svg, so only the characters a css color is written with are let through
    private static final Pattern SAFE_COLOR_PATTERN = Pattern.compile("[#\\w(),.%\\s-]+");
    private static final char NON_BREAKING_SPACE = '\u00A0';
    private static final String DEEP_HEADING_SELECTOR_PREFIX = "div.heading-";
    private static final int DEEP_HEADING_MIN_LEVEL = 7;
    private static final int DEEP_HEADING_MAX_LEVEL = 31;
    private static final String BOLD_SELECTOR = boldSelector();

    private static final String LOCALHOST = "localhost";
    public static final String HTTP_PROTOCOL_PREFIX = "http://";
    public static final String HTTPS_PROTOCOL_PREFIX = "https://";

    private static final Logger logger = Logger.getLogger(HtmlProcessor.class);

    private final FileResourceProvider fileResourceProvider;
    private final LocalizationSettings localizationSettings;
    private final HtmlLinksHelper httpLinksHelper;

    public HtmlProcessor(FileResourceProvider fileResourceProvider, LocalizationSettings localizationSettings, HtmlLinksHelper httpLinksHelper) {
        this.fileResourceProvider = fileResourceProvider;
        this.localizationSettings = localizationSettings;
        this.httpLinksHelper = httpLinksHelper;
    }

    public String processHtmlForExport(@NotNull String html, @NotNull ExportParams exportParams, @NotNull List<String> selectedRoleEnumValues) {
        return processHtmlForExport(html, exportParams, selectedRoleEnumValues, null);
    }

    public String processHtmlForExport(@NotNull String html, @NotNull ExportParams exportParams, @NotNull List<String> selectedRoleEnumValues, @Nullable DocxGenerationLog generationLog) {
        return processHtmlForExport(html, exportParams, selectedRoleEnumValues, Set.of(), generationLog);
    }

    /**
     * @param headingLevelsNumberedByTemplate levels of the headings the DOCX template numbers by itself, see {@link TemplateHeadingNumbering}
     */
    public String processHtmlForExport(@NotNull String html, @NotNull ExportParams exportParams, @NotNull List<String> selectedRoleEnumValues,
                                       @NotNull Set<Integer> headingLevelsNumberedByTemplate, @Nullable DocxGenerationLog generationLog) {
        // I. FIRST SECTION - manipulate HTML as a String. These changes are either not possible or not made easier with JSoup
        // ----------------

        // Replace all dollar-characters in HTML document before applying any regular expressions, as it has special meaning there
        html = encodeDollarSigns(html);

        // Remove all <pd4ml:page> tags which only have meaning for PD4ML library which we are not using.
        html = removePd4mlPageTags(html);

        // Change path of enum images from internal Polarion to publicly available
        html = html.replace("/ria/images/enums/", "/icons/default/enums/");

        //Was noticed that some externally imported/pasted elements (at this moment tables) contain strange extra block like
        //<div style="clear:both;"> with the duplicated content inside.
        //Potential fix below is simple: just hide these blocks.
        html = html.replace("style=\"clear:both;\"", "style=\"clear:both;display:none;\"");

        // Polarion 2612 renders the TOC macro for PDF as an anchor instead of <pd4ml:toc>
        html = replacePolarionTocAnchor(html);

        // fix HTML adding closing tag for <pd4ml:toc> - JSoup requires it
        html = html.replaceAll("(<pd4ml:toc[^>]*)(>)", "$1></pd4ml:toc>");

        if (exportParams.getRenderComments() != null) {
            html = processComments(html);
        }

        // II. SECOND SECTION - manipulate HTML as a JSoup document. These changes are vice versa fulfilled easier with JSoup.
        // ----------------

        String htmlForParsing = html;
        Document document = timedIfNotNull(generationLog, "Parse HTML with JSoup", () -> JSoupUtils.parseHtml(htmlForParsing));

        // From Polarion perspective h1 - is a document title, h2 are h1 heading etc. We are making such headings' uplifting here
        timedIfNotNull(generationLog, "Adjust document headings", () -> adjustDocumentHeadings(document));

        if (exportParams.isCutEmptyChapters()) {
            // Cut empty chapters if explicitly requested by user
            timedIfNotNull(generationLog, "Cut empty chapters", () -> cutEmptyChapters(document));
        }
        if (exportParams.getChapters() != null) {
            // Leave only chapters explicitly selected by user
            timedIfNotNull(generationLog, "Cut not needed chapters", () -> cutNotNeededChapters(document, exportParams.getChapters()));
        }
        if (!headingLevelsNumberedByTemplate.isEmpty()) {
            // Headings the template numbers would show the number twice. Must follow cutting chapters: chapters are selected by the outline numbers removed here
            timedIfNotNull(generationLog, "Cut heading numbers", () -> cutHeadingNumbers(document, headingLevelsNumberedByTemplate));
        }

        // Moves WorkItem content out of table wrapping it
        timedIfNotNull(generationLog, "Remove page break avoids", () -> removePageBreakAvoids(document));

        // Fixes nested HTML lists structure
        timedIfNotNull(generationLog, "Fix nested lists", () -> fixNestedLists(document));

        // Localize enumeration values
        timedIfNotNull(generationLog, "Localize enums", () -> localizeEnums(document, exportParams));

        // Polarion doesn't place table rows with th-tags into thead, placing them in table's tbody, which is wrong as table header won't
        // repeat on each next page if table is split across multiple pages. We are fixing this moving such rows into thead.
        timedIfNotNull(generationLog, "Fix table heads", () -> fixTableHeads(document));

        // If on next step we placed into thead rows which contain rowspan > 1 and this "covers" rows which are still in tbody, we are fixing
        // this here, moving such rows also in thead
        timedIfNotNull(generationLog, "Fix table head rowspan", () -> fixTableHeadRowspan(document));

        // Polarion renders LaTeX formulas as <img class="polarion-rte-formula" data-source="..."> with MathJax-rendered SVG in src.
        // Pandoc's HTML reader doesn't understand that structure and drops the content. Convert the img into
        // <script type="math/tex[; mode=display]">LATEX</script>, which Pandoc maps to native Word math (OMML).
        timedIfNotNull(generationLog, "Convert Polarion formulas", () -> convertPolarionFormulas(document));

        // Images with styles and "display: block" are searched here. For such images we do following: wrap them into div with text-align style
        // and value "right" if image margin is "auto 0px auto auto" or "center" otherwise.
        timedIfNotNull(generationLog, "Adjust image alignment", () -> adjustImageAlignment(document));

        // Adjusts WorkItem attributes tables to stretch to full page width for better usage of page space and better readability.
        // Also changes absolute widths of normal table cells from absolute values to "auto" if "Fit tables and images to page" is on
        timedIfNotNull(generationLog, "Adjust cell width", () -> adjustCellWidth(document));

        // Gives WorkItem attributes table cells the gray borders Polarion draws through its stylesheet, which pandoc never sees.
        timedIfNotNull(generationLog, "Adjust styles", () -> adjustStyles(document));

        // Font Awesome icons are empty <i> elements drawn by a web font, which pandoc never sees. Must precede aligning icons.
        timedIfNotNull(generationLog, "Convert Font Awesome icons", () -> convertFontAwesomeIcons(document));

        // Gives Polarion's icons the alignment and gap pdf-exporter's stylesheet gives them, which pandoc never sees.
        timedIfNotNull(generationLog, "Align icons", () -> alignIcons(document));

        // Keeps an enum value in the fields after a work item on one line, as pdf-exporter's stylesheet does. pandoc-service
        // turns white-space: nowrap into non-breaking spaces, so Word does not put the label on the line after its icon.
        timedIfNotNull(generationLog, "Keep enum values on one line", () -> keepEnumValuesOnOneLine(document));

        // ----
        // This sequence is important! We need first filter out Linked WorkItems and only then cut empty attributes,
        // cause after filtering Linked WorkItems can become empty. Also cutting local URLs should happen afterwards
        // as filtering workitems relies among other on anchors.
        if (!selectedRoleEnumValues.isEmpty()) {
            timedIfNotNull(generationLog, "Filter tabular linked work items", () -> filterTabularLinkedWorkItems(document, selectedRoleEnumValues));
            timedIfNotNull(generationLog, "Filter non-tabular linked work items", () -> filterNonTabularLinkedWorkItems(document, selectedRoleEnumValues));
        }
        timedIfNotNull(generationLog, "Fix tabular linked work items", () -> fixTabularLinkedWorkItems(document));
        timedIfNotNull(generationLog, "Fix non-tabular linked work items", () -> fixNonTabularLinkedWorkItems(document));

        if (exportParams.isCutEmptyWIAttributes()) {
            timedIfNotNull(generationLog, "Cut empty WI attributes", () -> cutEmptyWIAttributes(document));
        }
        // Rewrites Polarion Work Item hyperlinks so that they become intra-document anchor links. Should precede cutting local URLs.
        timedIfNotNull(generationLog, "Rewrite Polarion URLs", () -> rewritePolarionUrls(document));
        if (exportParams.isCutLocalUrls()) {
            timedIfNotNull(generationLog, "Cut local URLs", () -> cutLocalUrls(document));
        }
        // ----

        timedIfNotNull(generationLog, "Generate table of content", () -> addTableOfContent(document));

        timedIfNotNull(generationLog, "Renumber captions", () -> renumberCaptions(document));

        timedIfNotNull(generationLog, "Add table of figures", () -> addTableOfFigures(document));

        timedIfNotNull(generationLog, "Replace links", () -> replaceLinks(document));

        if (!StringUtils.isEmptyTrimmed(exportParams.getRemovalSelector())) {
            timedIfNotNull(generationLog, "Clear selectors", () -> clearSelectors(document, exportParams.getRemovalSelector()));
        }

        timedIfNotNull(generationLog, "Apply bold styles", () -> applyBoldStyles(document));

        html = LatexUtils.unwrapMathScriptCdata(document.body().html());

        // III. THIRD SECTION - and finally again back to manipulating HTML as a String.
        // ----------------

        // Jsoup may convert &dollar; back to $ in some cases, so we need to replace it again
        html = encodeDollarSigns(html);

        String htmlBeforeBase64 = html;
        html = timedIfNotNull(generationLog, "Encode resources as Base64", () -> replaceResourcesAsBase64Encoded(htmlBeforeBase64));

        // Do not change this entry order, '&nbsp;' can be used in the logic above, so we must cut them off as the last step
        html = cutExtraNbsp(html);
        return html;
    }

    private <T> T timedIfNotNull(@Nullable DocxGenerationLog generationLog, @NotNull String stageName, @NotNull java.util.function.Supplier<T> supplier) {
        if (generationLog != null) {
            return generationLog.timed(stageName, supplier);
        }
        return supplier.get();
    }

    private void timedIfNotNull(@Nullable DocxGenerationLog generationLog, @NotNull String stageName, @NotNull Runnable runnable) {
        if (generationLog != null) {
            generationLog.timed(stageName, runnable);
        } else {
            runnable.run();
        }
    }

    /**
     * Escapes dollar signs in HTML to prevent them from being interpreted as regex special characters.
     * Should be called after Jsoup parsing operations that may convert &dollar; back to $.
     *
     * @param html HTML content to escape
     * @return HTML with dollar signs replaced by &dollar; entity
     */
    @NotNull
    private String encodeDollarSigns(@NotNull String html) {
        return html.replace(DOLLAR_SIGN, DOLLAR_ENTITY);
    }

    @NotNull
    private String removePd4mlPageTags(@NotNull String html) {
        return RegexMatcher.get("(<pd4ml:page.*>)(.)").replace(html, regexEngine -> regexEngine.group(2));
    }

    private void adjustDocumentHeadings(@NotNull Document document) {
        Elements headings = document.select("h1, h2, h3, h4, h5, h6");

        for (Element heading : headings) {
            if (JSoupUtils.isH1(heading)) {
                heading.tagName(HtmlTag.DIV);
                // Pandoc gives the div with data-custom-style="Title" the Title style declared in the template
                heading.attr("data-custom-style", "Title");
            } else {
                int level = heading.tagName().charAt(1) - '0';
                int newLevel = Math.clamp((long) level - 1, 1, 6);
                heading.tagName("h" + newLevel);
            }
        }
    }

    /**
     * Removes the outline numbers Polarion writes as text in front of the headings of the given levels (a document with outline numbering on),
     * leaving the numbering of these headings to the heading styles of the template. Polarion wraps the number into two spans:
     * {@code <h2><span class="polarion-dle-workitem-fields-start"><span id="polarion_editor_field=outlineNumber">1.2</span>&nbsp;</span>Title</h2>}.
     * The inner span is not always marked as the outline number field: Polarion leaves the mark out on some headings of a document.
     * Such a span is taken for the number only inside the work item fields container Polarion renders, since nested spans outside it
     * are content of the heading, e.g. {@code <h2><span><span>2024</span></span> results</h2>} in a document without outline numbering.
     */
    @VisibleForTesting
    void cutHeadingNumbers(@NotNull Document document, @NotNull Set<Integer> headingLevels) {
        for (Element heading : document.select("h1, h2, h3, h4, h5, h6")) {
            if (!headingLevels.contains(heading.tagName().charAt(1) - '0')) {
                continue;
            }
            Element numberWrapper = getOutlineNumberWrapper(heading);
            if (numberWrapper != null) {
                numberWrapper.remove();
            }
        }
    }

    @Nullable
    private Element getOutlineNumberWrapper(@NotNull Element heading) {
        // The number is the first content of a heading, only anchors of the work item may precede it
        Node firstContent = heading.childNodes().stream()
                .filter(child -> !mayPrecedeOutlineNumber(child))
                .findFirst()
                .orElse(null);
        return firstContent instanceof Element element && isOutlineNumberWrapper(element) ? element : null;
    }

    private boolean mayPrecedeOutlineNumber(@NotNull Node node) {
        return (node instanceof TextNode textNode && textNode.isBlank())
                || (node instanceof Element element && element.tagName().equals(HtmlTag.A) && element.text().isBlank());
    }

    private boolean isOutlineNumberWrapper(@NotNull Element element) {
        if (!element.tagName().equals(SPAN) || element.children().size() != 1 || !isBlankText(element.ownText())) {
            return false;
        }
        Element number = element.child(0);
        if (!number.tagName().equals(SPAN)) {
            return false;
        }
        return number.id().equals(OUTLINE_NUMBER_FIELD_ID)
                || (element.hasClass(WORK_ITEM_FIELDS_START_CLASS) && number.children().isEmpty() && looksLikeOutlineNumber(number.text()));
    }

    private boolean isBlankText(@NotNull String text) {
        // Polarion separates the number from the heading's text with a non-breaking space, which String.isBlank() does not count as blank
        return text.replace(NON_BREAKING_SPACE, ' ').isBlank();
    }

    /**
     * An outline number is a single word ending with a digit: "3", "1.2.1", or with the numbering prefix of the document, "REQ-1.2".
     */
    private boolean looksLikeOutlineNumber(@NotNull String text) {
        String number = text.replace(NON_BREAKING_SPACE, ' ').trim();
        return !number.isEmpty() && number.chars().noneMatch(Character::isWhitespace) && Character.isDigit(number.charAt(number.length() - 1));
    }

    @NotNull
    @VisibleForTesting
    Document cutEmptyChapters(@NotNull Document document) {
        // 'Empty chapter' is a heading tag which doesn't have any visible content "under it",
        // i.e. there are only not visible or whitespace elements between itself and next heading of same/higher level or end of parent/document.

        // Process from lowest to highest priority (h6 to h1), otherwise logic can be broken
        for (int headingLevel = H_TAG_MIN_PRIORITY; headingLevel >= 1; headingLevel--) {
            removeEmptyHeadings(document, headingLevel);
        }

        return document;
    }

    private void removeEmptyHeadings(@NotNull Document document, int headingLevel) {
        List<Element> headingsToRemove = JSoupUtils.selectEmptyHeadings(document, headingLevel);
        for (Element heading : headingsToRemove) {

            // In addition to removing heading itself, remove all following empty siblings until next heading, but not comments as they can have special meaning
            // We don't check additionally if sibling is empty, because if a heading was selected for removal there are only empty siblings under it
            Node nextSibling = heading.nextSibling();
            while (nextSibling != null) {
                if (JSoupUtils.isHeading(nextSibling)) {
                    break;
                } else {
                    Node siblingToRemove = nextSibling instanceof Comment ? null : nextSibling;
                    nextSibling = nextSibling.nextSibling();
                    if (siblingToRemove != null) {
                        siblingToRemove.remove();
                    }
                }
            }

            heading.remove();
        }
    }

    @VisibleForTesting
    void cutNotNeededChapters(@NotNull Document document, @NotNull List<String> selectedChapters) {
        List<ChapterInfo> chapters = getChaptersInfo(document, selectedChapters);

        // Process chapters to remove unwanted ones
        for (ChapterInfo currentChapter : chapters) {
            if (!currentChapter.shouldKeep()) {
                // Remember parent element for possible future usage
                Element parent = currentChapter.heading().parent();

                // Collect first 2 page break comments in the block to remove
                List<Comment> topPageBreakComments = collectPageBreakComments(currentChapter);

                Node nextChapterNode = removeChapter(currentChapter);

                // Re-insert page break comments at the position where the block was removed
                if (nextChapterNode != null) {
                    // Insert before the next H1
                    for (Comment pageBreak : topPageBreakComments) {
                        nextChapterNode.before(pageBreak);
                    }
                } else if (parent != null) {
                    // Otherwise insert at the end of parent
                    for (Comment pageBreak : topPageBreakComments) {
                        parent.appendChild(pageBreak);
                    }
                }
            }
        }
    }

    @NotNull
    private List<ChapterInfo> getChaptersInfo(@NotNull Document document, @NotNull List<String> selectedChapters) {
        List<ChapterInfo> chapters = new ArrayList<>();

        for (Element h1 : document.select(HtmlTag.H1)) {
            boolean shouldKeep = false;

            // Extract chapter number from the h1 structure: <h1><span><span>NUMBER</span></span>...</h1>
            Elements innerSpans = h1.select("span > span");
            if (!innerSpans.isEmpty()) {
                String chapterNumber = Objects.requireNonNull(innerSpans.first()).text();
                shouldKeep = selectedChapters.contains(chapterNumber);
            }
            chapters.add(new ChapterInfo(h1, shouldKeep));
        }
        return chapters;
    }

    /**
     * Collects top PAGE_BREAK related comments starting from current to next chapter (H1 elements)
     */
    @NotNull
    private List<Comment> collectPageBreakComments(@NotNull ChapterInfo currentChapter) {
        List<Comment> topPageBreakComments = new ArrayList<>();
        Node current = currentChapter.heading().nextSibling();

        // Traverse siblings until we reach the next h1 or end of siblings
        while (current != null && !JSoupUtils.isH1(current) && !JSoupUtils.containsH1(current)) {
            // Collect top PAGE_BREAK comments at current level
            collectPageBreakComments(current, topPageBreakComments);
            current = current.nextSibling();
        }

        return topPageBreakComments;
    }

    /**
     * Recursively collects top PAGE_BREAK related comments from an element and its descendants,
     * but only first 2 of them: <!--PAGE_BREAK--> and then either <!--PORTRAIT_ABOVE--> or <!--LANDSCAPE_ABOVE-->,
     * the rest won't be relevant as they belong to removed content.
     */
    private void collectPageBreakComments(@NotNull Node node, @NotNull List<Comment> topPageBreakComments) {
        if (topPageBreakComments.size() < 2) {
            if (node instanceof Comment comment && isPageBreakComment(comment)) {
                topPageBreakComments.add(new Comment(comment.getData()));
            } else if (node instanceof Element element) {
                for (Node child : element.childNodes()) {
                    collectPageBreakComments(child, topPageBreakComments);
                }
            }
        }
    }

    private boolean isPageBreakComment(@NotNull Comment comment) {
        String commentData = comment.getData();
        return commentData.equals(PAGE_BREAK) || commentData.equals(LANDSCAPE_ABOVE) || commentData.equals(PORTRAIT_ABOVE);
    }

    @Nullable
    private Node removeChapter(@NotNull ChapterInfo currentChapter) {
        Node current = currentChapter.heading();
        Node nextChapterNode = null; // Can return null if no next chapter found

        // Remove chapter itself and all siblings between it and next h1-tag
        while (current != null) {
            Node next = current.nextSibling();
            current.remove();

            // Check if next sibling is H1
            if (next != null && (JSoupUtils.isH1(next) || JSoupUtils.containsH1(next))) {
                nextChapterNode = next;
                break;
            }

            current = next;
        }

        return nextChapterNode;
    }

    void removePageBreakAvoids(@NotNull Document document) {
        // Polarion wraps content of a work item as it is into table's cell with table's styling "page-break-inside: avoid"
        // if it's configured to avoid page breaks:
        //
        // <table style="page-break-inside:avoid;">
        //   <tr>
        //     <td>
        //       <CONTENT>
        //     </td>
        //   </tr>
        // </table>
        //
        // This styling "page-break-inside: avoid" doesn't influence rendering by pd4ml converter,
        // but breaks rendering of tables with help of WeasyPrint. Moreover, this configuration was initially introduced
        // for pd4ml converter because table headers are not repeated at page start when table takes more than 1 page.
        // Last drawback is not applied to WeasyPrint and thus such workaround can be safely removed.
        //
        // Taking into account that work item content can also contain tables this task should be done with cautious.
        // Removing "page-break-inside:avoid;" from table's styling doesn't help, tables are still broken. So, solution
        // is to remove that table wrapping at all. As a result above example should become just:
        //
        // <CONTENT>
        //

        Elements tables = document.select("table");
        for (Element table : tables) {
            String pageBreakInsideValue = getCssValue(table, CssProp.PAGE_BREAK_INSIDE);
            if (!pageBreakInsideValue.equals(CssProp.PAGE_BREAK_INSIDE_AVOID_VALUE)) {
                continue;
            }

            Element tbody = JSoupUtils.getSingleChildByTag(table, HtmlTag.TBODY);

            Element tr = JSoupUtils.getSingleChildByTag(tbody != null ? tbody : table, HtmlTag.TR);
            if (tr != null) {
                Element td = JSoupUtils.getSingleChildByTag(tr, HtmlTag.TD);
                if (td != null) {
                    // Move td's children to replace the table
                    for (Node contentNodes : td.childNodes()) {
                        table.before(contentNodes.clone());
                    }
                    table.remove();
                }
            }
        }
    }

    public void fixNestedLists(Document doc) {
        // Polarion generates not valid HTML for multi-level lists:
        //
        // <ol>
        //   <li>first item</li>
        //   <ol>
        //     <li>sub-item</li
        //   </ol>
        // </ol>
        //
        // By HTML specification ol/ul elements can contain only li-elements as their direct children.
        // So, valid HTML will be:
        //
        // <ol>
        //   <li>first item
        //     <ol>
        //       <li>sub-item</li
        //     </ol>
        //   </li>
        // </ol>
        //
        // This method fixes the problem described above.

        boolean modified;
        String listsSelector = String.format("%s, %s", HtmlTag.OL, HtmlTag.UL);
        do {
            modified = false;
            Elements lists = doc.select(listsSelector);

            for (Element list : lists) {
                modified = fixNestedLists(list);
                if (modified) {
                    break; // Restart to avoid concurrent modification
                }
            }
        } while (modified); // Repeat to cover all nesting levels, until the point when nothing was modified / fixed
    }

    private boolean fixNestedLists(@NotNull Element list) {
        for (Element child : list.children()) {
            if (child.tagName().equals(HtmlTag.OL) || child.tagName().equals(HtmlTag.UL)) {
                Element previousSibling = child.previousElementSibling();
                if (previousSibling != null && previousSibling.tagName().equals(HtmlTag.LI)) {
                    child.remove();
                    previousSibling.appendChild(child);
                    return true;
                }
            }
        }
        return false;
    }

    @VisibleForTesting
    void localizeEnums(@NotNull Document document, @NotNull ExportParams exportParams) {
        String localizationSettingsName = exportParams.getLocalization() != null ? exportParams.getLocalization() : NamedSettings.DEFAULT_NAME;
        Map<String, String> localizationMap = localizationSettings.load(exportParams.getProjectId(), SettingId.fromName(localizationSettingsName)).getLocalizationMap(exportParams.getLanguage());

        Elements enums = document.select("span.polarion-JSEnumOption");
        for (Element enumElement : enums) {
            // jsoup 1.23 puts a space for an <img> into text(), so the label is read from the text nodes only
            String label = enumElement.wholeText().replaceAll("\\s+", " ").trim();
            String replacementString = localizationMap.get(label);
            if (!StringUtils.isEmptyTrimmed(replacementString)) {
                replaceEnumLabel(enumElement, replacementString);
            }
        }
    }

    /**
     * Replaces the label text of an enum option in place while preserving child elements such as
     * the leading enum icon {@code <img>}. Using {@link Element#text(String)} directly would drop
     * the icon, since it removes all child nodes. The localized text replaces the first non-blank
     * text node (the visible label) in its original position, so it stays after the icon even when
     * the markup contains formatting whitespace; remaining non-blank text nodes are removed.
     */
    private void replaceEnumLabel(@NotNull Element enumElement, @NotNull String replacement) {
        boolean replaced = false;
        for (TextNode textNode : enumElement.textNodes()) {
            if (textNode.isBlank()) {
                continue;
            }
            if (replaced) {
                textNode.remove();
            } else {
                textNode.text(replacement);
                replaced = true;
            }
        }
        if (!replaced) {
            enumElement.appendText(replacement);
        }
    }

    @VisibleForTesting
    void fixTableHeads(@NotNull Document document) {
        Elements tables = document.select(HtmlTag.TABLE);
        for (Element table : tables) {
            List<Element> headerRows = JSoupUtils.getRowsWithHeaders(table);
            if (headerRows.isEmpty()) {
                continue;
            }

            Element header = table.selectFirst(HtmlTag.THEAD);
            if (header == null) {
                header = new Element(HtmlTag.THEAD);
                table.prependChild(header);
            }

            for (Element headerRow : headerRows) {
                // Parent of each header row can't be null as we got them as child nodes of a table
                if (!Objects.requireNonNull(headerRow.parent()).tagName().equals(HtmlTag.THEAD)) {
                    // Header row is located not in thead - moving it there
                    headerRow.remove();
                    header.appendChild(headerRow);
                }
            }
        }
    }

    /**
     * Fixes malformed tables where thead contains single one row which cells has rowspan attribute greater than 1.
     * Such cells semantically extend beyond the thead boundary, which causes incorrect table rendering.
     * This method extends thead by moving rows from tbody into thead to match the rowspan values.
     */
    @VisibleForTesting
    public void fixTableHeadRowspan(@NotNull Document document) {
        Elements tables = document.select(HtmlTag.TABLE);

        for (Element table : tables) {
            Element thead = table.selectFirst(HtmlTag.THEAD);
            if (thead != null) {
                Element headRow = getHeadRow(thead);
                if (headRow != null) {
                    int maxRowspan = getMaxRowspan(headRow);
                    // If all cells have rowspan=1 or no rowspan, nothing to fix
                    if (maxRowspan <= 1) {
                        continue;
                    }

                    List<Element> tbodyRows = JSoupUtils.getBodyRows(table);

                    // Move (maxRowspan - 1) rows from tbody to thead
                    int rowsToMove = Math.min(maxRowspan - 1, tbodyRows.size());
                    for (int i = 0; i < rowsToMove; i++) {
                        Element rowToMove = tbodyRows.get(i);
                        rowToMove.remove();
                        thead.appendChild(rowToMove);
                    }
                }
            }
        }
    }

    private Element getHeadRow(@NotNull Element thead) {
        Elements theadRows = thead.select("> tr");
        if (theadRows.size() != 1) {
            return null;
        }
        return theadRows.first();
    }

    private int getMaxRowspan(@NotNull Element headRow) {
        Elements cells = headRow.select("> th, > td");
        int maxRowspan = 1;

        // Find the maximum rowspan value
        for (Element cell : cells) {
            if (cell.hasAttr(ROWSPAN_ATTR)) {
                try {
                    int rowspan = Integer.parseInt(cell.attr(ROWSPAN_ATTR));
                    if (rowspan > maxRowspan) {
                        maxRowspan = rowspan;
                    }
                } catch (NumberFormatException e) {
                    // Ignore invalid rowspan values
                }
            }
        }
        return maxRowspan;
    }

    @VisibleForTesting
    void cutLocalUrls(@NotNull Document document) {
        // Looks for <a>-tags containing "/polarion/#" in its href attribute or for <a>-tags which href attribute starts with "http" and containing <img>-tag inside of it.
        // Then it moves content of such links outside it and removing links themselves.
        for (Element link : document.select(ANCHORS_WITH_HREF_SELECTOR)) {
            String href = link.attr(HtmlTagAttr.HREF);
            boolean cutUrl = href.contains(POLARION_URL_MARKER) || JSoupUtils.isImg(link.firstElementChild());
            if (cutUrl) {
                for (Node contentNodes : link.childNodes()) {
                    link.before(contentNodes.clone());
                }
                link.remove();
            }
        }
    }

    @VisibleForTesting
    void rewritePolarionUrls(@NotNull Document document) {
        Set<String> workItemAnchors = new HashSet<>();
        for (Element anchor : document.select("a[id^=work-item-anchor-]")) {
            workItemAnchors.add(anchor.id());
        }

        for (Element link : document.select(ANCHORS_WITH_HREF_SELECTOR)) {
            String href = link.attr(HtmlTagAttr.HREF);

            String afterProject = substringAfter(href, URL_PROJECT_ID_PREFIX);
            String projectId = substringBefore(afterProject, "/", false);
            String workItemId = extractWorkItemId(afterProject);

            if (afterProject == null || projectId == null || workItemId == null) {
                continue;
            }

            workItemId = substringBefore(workItemId, "&", true);
            workItemId = workItemId != null ? substringBefore(workItemId, "#", true) : null;
            if (!StringUtils.isEmpty(workItemId)) {
                String expectedAnchorId = "work-item-anchor-" + projectId + "/" + workItemId;
                if (workItemAnchors.contains(expectedAnchorId)) {
                    link.attr(HtmlTagAttr.HREF, "#" + expectedAnchorId);
                }
            }
        }
    }

    private String extractWorkItemId(@Nullable String afterProject) {
        String workItemId = substringAfter(afterProject, URL_WORK_ITEM_ID_PREFIX);
        if (workItemId != null) {
            return workItemId;
        } else {
            String wikiPath = substringAfter(afterProject, WIKI_PATH_PREFIX);
            return substringAfter(wikiPath, WORK_ITEM_ID_IN_WIKI_PATH_PREFIX);
        }
    }

    @Nullable
    private String substringBefore(@Nullable String str, @NotNull String marker, boolean initialStringIfNotFound) {
        if (str != null && str.contains(marker)) {
            return str.substring(0, str.indexOf(marker));
        } else {
            return initialStringIfNotFound ? str : null;
        }
    }

    @Nullable
    private String substringAfter(@Nullable String str, @NotNull String marker) {
        return str != null && str.contains(marker) ? str.substring(str.indexOf(marker) + marker.length()) : null;
    }

    private void filterTabularLinkedWorkItems(@NotNull Document document, @NotNull List<String> selectedRoleEnumValues) {
        Elements linkedWorkItemsCells = document.select("td[id='polarion_editor_field=linkedWorkItems']");
        for (Element linkedWorkItemsCell : linkedWorkItemsCells) {
            filterByRoles(linkedWorkItemsCell, selectedRoleEnumValues);
        }
    }

    @VisibleForTesting
    void filterNonTabularLinkedWorkItems(@NotNull Document document, @NotNull List<String> selectedRoleEnumValues) {
        Elements linkedWorkItemsContainers = document.select("span[id='polarion_editor_field=linkedWorkItems']");
        for (Element linkedWorkItemsContainer : linkedWorkItemsContainers) {
            filterByRoles(linkedWorkItemsContainer, selectedRoleEnumValues);
        }
    }

    private void filterByRoles(@NotNull Element linkedWorkItemsContainer, @NotNull List<String> selectedRoleEnumValues) {
        Element nextChild = linkedWorkItemsContainer.firstElementChild();

        List<LinkedWorkitemNodes> linkedWorkitemNodesList = new LinkedList<>();
        while (nextChild != null) {
            LinkedWorkitemNodes linkedWorkitemNodes = extractLinkedWorkItemNodes(nextChild);
            if (linkedWorkitemNodes != null) {
                nextChild = linkedWorkitemNodes.getNextSibling();
                if (!selectedRoleEnumValues.contains(linkedWorkitemNodes.role)) {
                    linkedWorkitemNodes.removeAll();
                } else {
                    linkedWorkitemNodesList.add(linkedWorkitemNodes);
                }
            } else {
                nextChild = nextChild.nextElementSibling(); // Unrecognized structure, skip this element but keep processing the rest
            }
        }

        for (int i = 0; i < linkedWorkitemNodesList.size(); i++) {
            if (i < linkedWorkitemNodesList.size() - 1) {
                linkedWorkitemNodesList.get(i).appendComma(); // Separate each group by comma
            } else {
                linkedWorkitemNodesList.get(i).removeBr(); // Remove br-tag after last group
            }
        }
    }

    private void fixTabularLinkedWorkItems(@NotNull Document document) {
        Elements linkedWorkItemsCells = document.select("td[id='polarion_editor_field=linkedWorkItems']");
        for (Element linkedWorkItemsCell : linkedWorkItemsCells) {
            fixLinkedWorkItems(linkedWorkItemsCell);
        }
    }

    private void fixNonTabularLinkedWorkItems(@NotNull Document document) {
        Elements linkedWorkItemsCells = document.select("span[id='polarion_editor_field=linkedWorkItems']");
        for (Element linkedWorkItemsCell : linkedWorkItemsCells) {
            fixLinkedWorkItems(linkedWorkItemsCell);
        }
    }

    private void fixLinkedWorkItems(@NotNull Element linkedWorkItemsContainer) {
        Element nextChild = linkedWorkItemsContainer.firstElementChild();

        while (nextChild != null) {
            LinkedWorkitemNodes linkedWorkitemNodes = extractLinkedWorkItemNodes(nextChild);
            if (linkedWorkitemNodes != null) {
                nextChild = linkedWorkitemNodes.getNextSibling();

                // Role of linked WorkItem is wrapped in div-tag which then takes whole line when converted into DOCX.
                // We here are changing these divs on spans to allow them to be inlined.
                linkedWorkitemNodes.roleElement.tagName(HtmlTag.SPAN);
            } else {
                nextChild = nextChild.nextElementSibling(); // Unrecognized structure, skip this element but keep processing the rest
            }
        }
    }

    private LinkedWorkitemNodes extractLinkedWorkItemNodes(@NotNull Element nextChild) {
        Element roleElement = null;
        String role = null;
        if (nextChild.tagName().equals(HtmlTag.DIV)) {
            Element internalElement = nextChild.children().size() == 1 ? nextChild.firstElementChild() : null;
            if (internalElement != null && internalElement.tagName().equals(HtmlTag.SPAN) && !internalElement.text().isBlank()) {
                roleElement = nextChild;
                role = internalElement.text();
            }
        }
        if (roleElement == null) {
            return null; // Not expected elements structure
        }

        TextNode colonNode = extractColonNode(roleElement.nextSibling());
        if (colonNode == null) {
            return null; // Not expected elements structure
        }

        // A link marked as suspect is rendered with an extra icon element placed between the colon and the linked
        // WorkItem, so it must be skipped over (and removed together with the rest) instead of failing recognition.
        Element suspectElement = extractSuspectElement(colonNode.nextSibling());
        Node nodeAfterColon = suspectElement != null ? suspectElement.nextSibling() : colonNode.nextSibling();

        Element linkedWorkItemElement = extractLinkedWorkItemElement(nodeAfterColon);
        if (linkedWorkItemElement == null) {
            return null; // Not expected elements structure
        }

        // Only a link of a document rendered inside a collection carries the revision of its target
        TextNode revisionNode = extractRevisionNode(linkedWorkItemElement.nextSibling());

        // There will be no br-tag after last linked WorkItem, so not obligatory
        Element brElement = extractBrElement(linkedWorkItemElement.nextElementSibling());

        return new LinkedWorkitemNodes(role, roleElement, colonNode, suspectElement, linkedWorkItemElement, revisionNode, brElement);
    }

    /**
     * Detects the revision Polarion renders after a linked WorkItem of a document which is exported from a collection:
     * the text " : 297608" right after the element of the item, naming the revision the collection holds the document of
     * that item at. It belongs to its link, so it has to go when the link is filtered out and a separating comma has to
     * follow it rather than split it from the item.
     */
    @VisibleForTesting
    TextNode extractRevisionNode(@Nullable Node node) {
        if (node instanceof TextNode textNode && LINKED_WORK_ITEM_REVISION.matcher(textNode.text()).matches()) {
            return textNode;
        } else {
            return null;
        }
    }

    private TextNode extractColonNode(@Nullable Node node) {
        if (node instanceof TextNode textNode && textNode.text().contains(":")) {
            return textNode;
        } else {
            return null;
        }
    }

    /**
     * Detects the element holding the linked WorkItem. A resolvable link is rendered as a hyperlink, while a link whose
     * target no longer exists is rendered as an icon plus the plain item id, with no anchor at all - both forms must be
     * recognized, otherwise a single deleted WorkItem leaves the role labels of all remaining links block-level.
     * An anchor of any other kind means an unexpected structure rather than a deleted WorkItem.
     */
    private Element extractLinkedWorkItemElement(@Nullable Node node) {
        if (!(node instanceof Element element)) {
            return null;
        }
        if (!element.select("> a.polarion-Hyperlink").isEmpty()) {
            return element;
        }
        // Recognition is destructive, filterByRoles removes what it recognizes, so the deleted form is matched on its
        // icon as well as its text rather than on the absence of an anchor alone.
        return element.selectFirst(HtmlTag.A) == null && element.selectFirst(HtmlTag.IMG) != null && !element.text().isBlank() ? element : null;
    }

    /**
     * Detects the icon element which Polarion renders for a link marked as suspect. It is recognized structurally: it
     * holds an image and no anchor at all. The element of a deleted WorkItem looks the same apart from carrying the id
     * of the item as text, so only an element without text is a suspect icon.
     */
    @VisibleForTesting
    Element extractSuspectElement(@Nullable Node node) {
        if (node instanceof Element element && element.selectFirst(HtmlTag.A) == null && element.selectFirst(HtmlTag.IMG) != null && element.text().isBlank()) {
            return element;
        } else {
            return null;
        }
    }

    private Element extractBrElement(@Nullable Element element) {
        return element != null && element.tagName().equals(HtmlTag.BR) ? element : null;
    }

    @VisibleForTesting
    void cutEmptyWIAttributes(@NotNull Document document) {
        cutEmptyWIAttributesInTables(document);
        cutEmptyWIAttributesInText(document);
    }

    private void cutEmptyWIAttributesInTables(@NotNull Document document) {
        // Iterates through <td class="polarion-dle-workitem-fields-end-table-value"> elements and if they are empty (no value) removes enclosing them tr-elements
        Elements attributeValueCells = document.select("td." + WORK_ITEM_FIELDS_END_TABLE_VALUE_CLASS);
        for (Element attributeValueCell : attributeValueCells) {
            if (attributeValueCell.text().isEmpty()) {
                Element parent = attributeValueCell.parent();
                if (parent != null && parent.nodeName().equals(HtmlTag.TR)) {
                    parent.remove();
                }
            }
        }
    }

    private void cutEmptyWIAttributesInText(@NotNull Document document) {
        // Iterates through sequential spans and if second one in this sequence has title="This field is empty", removes such sequence.
        // Finally removes comma separator which and if precedes this sequence
        Elements sequentialSpans = document.select("span > span");
        for (Element span : sequentialSpans) {
            if (EMPTY_FIELD_TITLE.equals(span.attr("title"))) {
                Element parent = span.parent();
                if (parent != null) {
                    Node previousSibling = parent.previousSibling();
                    if (previousSibling instanceof TextNode previousSiblingTextNode && COMMA_SEPARATOR.equals(previousSiblingTextNode.text())) {
                        previousSiblingTextNode.remove();
                    }
                    parent.remove();
                }
            }
        }
    }

    public void convertPolarionFormulas(@NotNull Document document) {
        for (Element img : document.select("img.polarion-rte-formula[data-source]")) {
            String latex = img.attr("data-source");
            if (latex.isEmpty()) {
                continue;
            }

            // Polarion stores MathJax-flavored LaTeX, which Pandoc's texmath reader cannot always parse. Normalize it
            // (drop formatting <br> tags, rewrite plain-TeX matrix macros and \cr separators) so Pandoc can convert it
            // to native Word equations instead of leaking the raw source as text. See LatexUtils for the rationale.
            latex = LatexUtils.sanitizeFormulaSource(latex);

            // Polarion marks block formulas with data-inline="false"; inline formulas have no data-inline attribute at all.
            boolean display = "false".equals(img.attr("data-inline"));
            Element script = new Element("script").attr("type", display ? "math/tex; mode=display" : "math/tex");
            // DataNode keeps the LaTeX source unescaped when serialized. Using script.text(latex) would HTML-escape characters
            // like '&' (used as the column separator in aligned/array environments) into '&amp;', which Pandoc then receives
            // literally and fails to parse as LaTeX.
            script.appendChild(new DataNode(latex));
            // Word renders <m:oMath> as centered "display-style" whenever it is the only content in its <w:p>. For an inline
            // formula we want it anchored to the baseline next to surrounding text, so prepend a zero-width space that
            // becomes an empty <w:r> in the paragraph and forces Word's inline rendering path.
            if (!display) {
                img.before(new TextNode("\u200B"));
            }
            img.replaceWith(script);
        }
    }

    private static @NotNull String boldSelector() {
        List<String> selectors = new ArrayList<>(List.of(
                "span.polarion-dle-workitem-title",
                "span." + WORK_ITEM_FIELDS_START_CLASS,
                "td." + WORK_ITEM_FIELDS_END_TABLE_LABEL_CLASS,
                "h1", "h2", "h3", "h4", "h5", "h6"
        ));
        for (int level = DEEP_HEADING_MIN_LEVEL; level <= DEEP_HEADING_MAX_LEVEL; level++) {
            selectors.add(DEEP_HEADING_SELECTOR_PREFIX + level);
        }
        return String.join(COMMA_SEPARATOR, selectors);
    }

    @VisibleForTesting
    void applyBoldStyles(@NotNull Document document) {
        for (Element element : document.select(BOLD_SELECTOR)) {
            CSSDeclarationList cssStyles = parseCss(element.attr(HtmlTagAttr.STYLE));
            if (CssUtils.getPropertyValue(cssStyles, CssProp.FONT_WEIGHT).isEmpty()) {
                CssUtils.setPropertyValue(cssStyles, CssProp.FONT_WEIGHT, CssProp.FONT_WEIGHT_BOLD_VALUE);
                element.attr(HtmlTagAttr.STYLE, cssStyles.getAsCSSString());
            }
        }
    }

    @VisibleForTesting
    void adjustImageAlignment(@NotNull Document document) {
        Elements images = document.select(HtmlTag.IMG);
        for (Element image : images) {
            if (image.hasAttr(HtmlTagAttr.STYLE)) {
                String style = image.attr(HtmlTagAttr.STYLE);
                CSSDeclarationList cssStyles = parseCss(style);

                String displayValue = CssUtils.getPropertyValue(cssStyles, CssProp.DISPLAY);
                if (!CssProp.DISPLAY_BLOCK_VALUE.equals(displayValue)) {
                    continue;
                }

                Element wrapper = new Element(HtmlTag.DIV);

                String marginValue = CssUtils.getPropertyValue(cssStyles, CssProp.MARGIN);
                if (RIGHT_ALIGNMENT_MARGIN.equals(marginValue)) {
                    wrapper.attr(HtmlTagAttr.STYLE, String.format("%s: %s;", CssProp.TEXT_ALIGN, CssProp.TEXT_ALIGN_RIGHT_VALUE));
                } else {
                    wrapper.attr(HtmlTagAttr.STYLE, String.format("%s: %s;", CssProp.TEXT_ALIGN, CssProp.TEXT_ALIGN_CENTER_VALUE));
                }

                Element previousSibling = image.previousElementSibling();
                if (previousSibling != null) {
                    previousSibling.after(wrapper);
                } else {
                    Element parent = image.parent();
                    Objects.requireNonNullElse(parent, document.body()).prependChild(wrapper);
                }
                image.remove();
                wrapper.appendChild(image);
            }
        }
    }

    @VisibleForTesting
    void adjustCellWidth(@NotNull Document document) {
        autoCellWidth(document);

        Elements wiAttrTables = document.select("table." + WORK_ITEM_FIELDS_END_TABLE_CLASS);
        for (Element table : wiAttrTables) {
            table.attr(HtmlTagAttr.STYLE, "width: 100%");

            // vertical-align is explicit because the reference document's table style bottom-aligns the first row
            Elements attrNameCells = table.select("td." + WORK_ITEM_FIELDS_END_TABLE_LABEL_CLASS);
            for (Element attrNameCell : attrNameCells) {
                attrNameCell.attr(HtmlTagAttr.STYLE, "width: 20%; vertical-align: top");
            }

            Elements attrNameValues = table.select("td." + WORK_ITEM_FIELDS_END_TABLE_VALUE_CLASS);
            for (Element attrNameValue : attrNameValues) {
                attrNameValue.attr(HtmlTagAttr.STYLE, "width: 80%; vertical-align: top");
            }
        }
    }

    @VisibleForTesting
    void adjustStyles(@NotNull Document document) {
        // workitems fields table
        // "Preserve table styles" draws a cell without a border of its own in solid black.
        Elements cells = document.select("td." + WORK_ITEM_FIELDS_END_TABLE_LABEL_CLASS + COMMA_SEPARATOR + "td." + WORK_ITEM_FIELDS_END_TABLE_VALUE_CLASS);
        for (Element cell : cells) {
            CSSDeclarationList cssStyles = parseCss(cell.attr(HtmlTagAttr.STYLE));
            if (CssUtils.getPropertyValue(cssStyles, CssProp.BORDER).isEmpty()) {
                CssUtils.setPropertyValue(cssStyles, CssProp.BORDER, WORK_ITEM_FIELDS_END_TABLE_BORDER_VALUE);
                cell.attr(HtmlTagAttr.STYLE, cssStyles.getAsCSSString());
            }
        }
    }

    /**
     * Mirrors the icon rules of pdf-exporter's dle-pdf-export.css, as inline style: pandoc reads no stylesheet.
     * A document or work item type icon is centered unless its own style says otherwise. An enum icon is centered
     * although Polarion writes "vertical-align: bottom" into it, as pdf-exporter overrides that with !important.
     */
    @VisibleForTesting
    void alignIcons(@NotNull Document document) {
        for (Element icon : document.select("img." + POLARION_ICONS_CLASS + COMMA_SEPARATOR + "." + ENUM_OPTION_CLASS + " img")) {
            CSSDeclarationList cssStyles = parseCss(icon.attr(HtmlTagAttr.STYLE));
            boolean enumIcon = icon.parents().stream().anyMatch(parent -> parent.hasClass(ENUM_OPTION_CLASS));
            if (enumIcon || CssUtils.getPropertyValue(cssStyles, CssProp.VERTICAL_ALIGN).isEmpty()) {
                CssUtils.setPropertyValue(cssStyles, CssProp.VERTICAL_ALIGN, CssProp.VERTICAL_ALIGN_MIDDLE_VALUE);
            }
            if (icon.hasClass(POLARION_ICONS_CLASS) && CssUtils.getPropertyValue(cssStyles, CssProp.MARGIN_RIGHT).isEmpty()) {
                CssUtils.setPropertyValue(cssStyles, CssProp.MARGIN_RIGHT, ICON_GAP);
            }
            icon.attr(HtmlTagAttr.STYLE, cssStyles.getAsCSSString());
        }
    }

    /**
     * Mirrors the enum value rule of pdf-exporter's dle-pdf-export.css, as inline style: pandoc reads no stylesheet.
     * Only the fields after a work item get it. In the table of those fields a label of several words still wraps.
     */
    @VisibleForTesting
    void keepEnumValuesOnOneLine(@NotNull Document document) {
        for (Element enumValue : document.select("." + WORK_ITEM_FIELDS_END_CLASS + " ." + ENUM_OPTION_CLASS)) {
            CSSDeclarationList cssStyles = parseCss(enumValue.attr(HtmlTagAttr.STYLE));
            CssUtils.setPropertyValue(cssStyles, CssProp.WHITE_SPACE, CssProp.WHITE_SPACE_NOWRAP_VALUE);
            enumValue.attr(HtmlTagAttr.STYLE, cssStyles.getAsCSSString());
        }
    }

    /**
     * Replaces each empty Font Awesome {@code <i>} with an image of its glyph, read from the SVGs Polarion bundles and
     * filled with the color the icon is drawn in. pandoc-service rasterizes the SVG. The image takes the class of Polarion's
     * other icons, so {@link #alignIcons} aligns it like them. An icon whose SVG cannot be read stays as it was.
     */
    @VisibleForTesting
    void convertFontAwesomeIcons(@NotNull Document document) {
        Map<String, Optional<FontAwesomeSvg>> svgCache = new HashMap<>();
        for (Element icon : document.select(HtmlTag.I + "[class*=" + FONT_AWESOME_CLASS_PREFIX + "]")) {
            if (!icon.children().isEmpty() || !icon.text().isBlank()) {
                continue;
            }
            String folder = icon.classNames().stream().map(FONT_AWESOME_STYLE_FOLDERS::get).filter(Objects::nonNull)
                    .findFirst().orElse(FONT_AWESOME_SOLID_FOLDER);
            // A class like fa-fw is no icon, and only the SVG of a real icon name is found
            Optional<FontAwesomeSvg> svg = icon.classNames().stream()
                    .filter(className -> className.startsWith(FONT_AWESOME_CLASS_PREFIX) && !FONT_AWESOME_STYLE_FOLDERS.containsKey(className))
                    .map(className -> svgCache.computeIfAbsent(folder + "/" + className.substring(FONT_AWESOME_CLASS_PREFIX.length()), this::readFontAwesomeSvg))
                    .flatMap(Optional::stream)
                    .findFirst();
            if (svg.isPresent()) {
                Element image = fontAwesomeIconImage(svg.get(), getFontAwesomeIconColor(icon));
                // A removal selector written for the icon's classes or id still finds its image
                image.attr(CLASS, icon.className()).addClass(POLARION_ICONS_CLASS);
                if (!icon.id().isEmpty()) {
                    image.id(icon.id());
                }
                icon.replaceWith(image);
            } else {
                logger.warn("No Font Awesome SVG found for the icon with the classes '" + icon.className() + "', it is left out of the export");
            }
        }
    }

    private Optional<FontAwesomeSvg> readFontAwesomeSvg(@NotNull String folderAndName) {
        byte[] bytes = fileResourceProvider.getResourceAsBytes(FONT_AWESOME_SVGS_PATH + folderAndName + ".svg");
        String svg = bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
        Matcher viewBox = SVG_VIEW_BOX_PATTERN.matcher(svg);
        // A missing file can come back as Polarion's login page instead of nothing
        if (!svg.contains("<svg") || !viewBox.find()) {
            return Optional.empty();
        }
        return viewBoxAspectRatio(viewBox.group(1), viewBox.group(2)).map(aspectRatio -> new FontAwesomeSvg(svg, aspectRatio));
    }

    @VisibleForTesting
    static Optional<Double> viewBoxAspectRatio(@NotNull String width, @NotNull String height) {
        try {
            double heightValue = Double.parseDouble(height);
            return heightValue > 0 ? Optional.of(Double.parseDouble(width) / heightValue) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    @Nullable
    private String getFontAwesomeIconColor(@NotNull Element icon) {
        for (Element element = icon; element != null; element = element.parent()) {
            String color = getCssValue(element, CssProp.COLOR).trim();
            // The SVG is a separate document, so it cannot take a color from the HTML around it
            if (!color.isEmpty() && !FONT_AWESOME_PARENT_COLOR_VALUES.contains(color.toLowerCase(Locale.ROOT))) {
                return SAFE_COLOR_PATTERN.matcher(color).matches() ? color : null;
            }
        }
        return null;
    }

    private Element fontAwesomeIconImage(@NotNull FontAwesomeSvg svg, @Nullable String color) {
        String coloredSvg = color == null ? svg.content() : svg.content().replaceFirst("<svg", "<svg fill=\"" + color + "\"");
        String width = Math.round(FONT_AWESOME_ICON_HEIGHT_PX * svg.aspectRatio()) + "px";
        return new Element(HtmlTag.IMG)
                .attr(HtmlTagAttr.SRC, "data:" + MIME_TYPE_SVG + ";base64," + Base64.getEncoder().encodeToString(coloredSvg.getBytes(StandardCharsets.UTF_8)))
                .attr(HtmlTagAttr.STYLE, CssProp.WIDTH + ": " + width + "; " + CssProp.HEIGHT + ": " + FONT_AWESOME_ICON_HEIGHT_PX + "px;");
    }

    private void autoCellWidth(@NotNull Document document) {
        // Searches for <td> or <th> elements of regular tables whose width in styles specified not in percentage.
        // If they contain absolute values we replace them with auto, otherwise tables containing them can easily go outside boundaries of a page.
        Elements cells = document.select(String.format("%s, %s", HtmlTag.TH, HtmlTag.TD));
        for (Element cell : cells) {
            if (cell.hasAttr(HtmlTagAttr.STYLE)) {
                String style = cell.attr(HtmlTagAttr.STYLE);
                CSSDeclarationList cssStyles = parseCss(style);

                String widthValue = CssUtils.getPropertyValue(cssStyles, CssProp.WIDTH);
                if (!widthValue.isEmpty() && !widthValue.contains("%")) {
                    CssUtils.setPropertyValue(cssStyles, CssProp.WIDTH, CssProp.WIDTH_AUTO_VALUE);
                    cell.attr(HtmlTagAttr.STYLE, cssStyles.getAsCSSString());
                }
            }
        }
    }

    @NotNull
    @VisibleForTesting
    String processComments(@NotNull String html) {
        html = RegexMatcher.get("\\[span class=comment level-(?<level>\\d+)\\]").replace(html, regexEngine -> {
            String nestingLevel = regexEngine.group("level");
            return String.format("<span class='comment level-%s'>", nestingLevel);
        });
        html = html.replace("[span class=meta]", "<span class='meta'>");
        html = html.replace("[span class=details]", "<span class='details'>");
        html = html.replace("[span class=date]", "<span class='date'>");
        html = html.replace("[span class=status-resolved]", "<span class='status-resolved'>");
        html = html.replace("[span class=author]", "<span class='author'>");
        html = html.replace("[span class=text]", "<span class='text'>");
        html = html.replace("[span class=unreferenced-comments-delimiter]", "<span class='unreferenced-comments-delimiter'>");
        html = html.replace(COMMENT_END, SPAN_END_TAG);

        Document parsedHtml = Jsoup.parse(html);
        processComments(parsedHtml.body().children(), 0);

        return parsedHtml.html();
    }

    private int processComments(@NotNull Elements elements, int startingIndex) {
        int index = startingIndex;
        for (Element element : elements) {
            if (isComment(element)) {
                Element parent = element.parent();
                Element prevSibling = element.previousElementSibling();

                List<Element> elementsToInsert = transformComment(element, String.valueOf(index));
                element.remove();
                if (prevSibling != null) {
                    for (Element elementToInsert : elementsToInsert) {
                        prevSibling.after(elementToInsert);
                        prevSibling = elementToInsert;
                    }
                } else if (parent != null) {
                    parent.insertChildren(0, elementsToInsert);
                }
                index++;
            } else if (!element.children().isEmpty()) {
                index = processComments(element.children(), index);
            }
        }
        return index;
    }

    private boolean isComment(@NotNull Element element) {
        return SPAN.equals(element.nodeName()) && element.classNames().contains("comment");
    }

    private List<Element> transformComment(@NotNull Element commentElement, @NotNull String index) {
        Element commentStart = new Element(SPAN);
        commentStart.attr(CLASS, COMMENT_START_CLASS);
        commentStart.id(index);

        Element textElement = extractChildSpanByClassName(commentElement, TEXT);
        if (textElement != null) {
            // Keeps the <br/> between the lines CommentTextRenderer made; pandoc writes each as a line break of the comment.
            commentStart.appendChildren(textElement.childNodesCopy());
        }

        Element metaElement = extractChildSpanByClassName(commentElement, META);
        if (metaElement != null) {
            Element authorElement = extractChildSpanByClassName(metaElement, AUTHOR);
            if (authorElement != null) {
                commentStart.attr(AUTHOR, authorElement.text());
            }
            Element dateElement = extractChildSpanByClassName(metaElement, DATE);
            if (dateElement != null) {
                commentStart.attr(DATE, dateElement.text());
            }
        }

        Element commentEnd = new Element(SPAN);
        commentEnd.attr(CLASS, COMMENT_END_CLASS);
        commentEnd.id(index);

        return List.of(commentStart, commentEnd);
    }

    private Element extractChildSpanByClassName(@NotNull Element parentElement, @NotNull String className) {
        for (Element element : parentElement.children()) {
            if (SPAN.equals(element.nodeName()) && element.classNames().contains(className)) {
                return element;
            }
        }
        return null;
    }

    @NotNull
    @VisibleForTesting
    public String cutExtraNbsp(@NotNull String html) {
        //Polarion editfield inserts a lot of extra nbsp. Also, user can copy&paste html from different sources
        //which may contain a lot of nbsp too. This may occasionally result in exceeding page width lines.
        //Seems that there is no better solution than basically remove them completely.
        return html.replaceAll("&nbsp;|\u00A0", " ");
    }

    public void clearSelectors(@NotNull Document document, @NotNull String clearSelector) {
        Elements elementsToRemove = document.select(clearSelector);
        elementsToRemove.remove();
    }

    /**
     * Reassigns caption numbers ("Table 1", "Figure 2", ...) following the visual (DOM) order of the captions.
     * <p>
     * Polarion generates caption numbers server-side via a single stateful counter that increments in render
     * order (see {@code RichTextCaption.render} / {@code CaptionIdGenerator}). For export Polarion renders
     * all wiki/macro blocks first (see {@code ServerRichTextDocumentBase.renderImpl}) and only then the document's
     * own parts. When a macro re-renders a work item's rich text that already contains a numbered caption, the
     * macro copy grabs the lower number, so the numbering ends up reversed relative to what the editor shows
     * (the editor numbers captions with CSS counters, i.e. in DOM order). We restore DOM-order numbering here.
     */
    @VisibleForTesting
    @SuppressWarnings("java:S135") // several continue used to keep logic simple
    void renumberCaptions(@NotNull Document document) {
        Map<String, Integer> sequenceCounters = new HashMap<>();
        // Restrict to paragraph-wrapped captions, i.e. the ones actually rendered as captions in the document body.
        for (Element captionSpan : document.select("p.polarion-rte-caption-paragraph span.polarion-rte-caption[data-sequence]")) {
            String sequence = captionSpan.dataset().get("sequence");
            if (StringUtils.isEmpty(sequence)) {
                continue;
            }
            Node numberNode = captionSpan.childNodes().stream().filter(TextNode.class::isInstance).findFirst().orElse(null);
            if (!(numberNode instanceof TextNode numberTextNode) || !numberTextNode.text().trim().matches("\\d+")) {
                continue;
            }
            int nextNumber = sequenceCounters.merge(sequence, 1, Integer::sum);
            if (!numberTextNode.text().trim().equals(String.valueOf(nextNumber))) {
                numberTextNode.text(String.valueOf(nextNumber));
            }
        }
    }

    @VisibleForTesting
    void addTableOfFigures(@NotNull Document document) {
        for (Element tofPlaceholder : document.select("div[id*=macro name=tof][data-sequence]")) {
            String label = tofPlaceholder.dataset().get("sequence");
            Element placeholder = new Element("p");
            placeholder.text(label.equals("Figure") ? "TOF_PLACEHOLDER" : "TOT_PLACEHOLDER");
            tofPlaceholder.before(placeholder);
            tofPlaceholder.remove();
        }
    }

    @VisibleForTesting
    void addTableOfContent(@NotNull Document document) {
        Elements tocElements = document.getElementsByTag("pd4ml:toc");

        for (Element tocElement : tocElements) {
            Element placeholder = new Element("p");
            placeholder.text("TOC_PLACEHOLDER");
            tocElement.before(placeholder);
            removeLineBreakAfterTable(tocElement);
            tocElement.remove();
        }
    }

    /**
     * Drops the line break Polarion writes behind the table of contents, which becomes an empty paragraph.
     * <p>
     * The tables of figures and of tables carry none, and the editor shows no gap after any of the three, so
     * the exported document gets none either. Reported in #399.
     * </p>
     */
    private void removeLineBreakAfterTable(@NotNull Element tocElement) {
        Node next = tocElement.nextSibling();
        while (next instanceof TextNode textNode && textNode.isBlank()) {
            next = next.nextSibling();
        }
        if (next instanceof Element element && HtmlTag.BR.equals(element.tagName())) {
            element.remove();
        }
    }

    @SneakyThrows
    @SuppressWarnings({"java:S5852", "java:S5857"}) //need by design
    public String replaceResourcesAsBase64Encoded(String html) {
        return MediaUtils.inlineBase64Resources(html, fileResourceProvider);
    }

    public String internalizeLinks(String html) {
        return httpLinksHelper.internalizeLinks(html);
    }

    public void replaceLinks(@NotNull Document document) {
        String baseUrl = getBaseUrl();
        Elements links = document.select(ANCHORS_WITH_HREF_SELECTOR);
        for (Element link : links) {
            String originalHref = link.attr(HtmlTagAttr.HREF);
            if (isRelativeLink(originalHref)) {
                String absoluteUrl = resolveUrl(baseUrl, originalHref);
                link.attr(HtmlTagAttr.HREF, absoluteUrl);
            }
        }
    }

    @VisibleForTesting
    boolean isRelativeLink(String url) {
        return !(url.startsWith(HTTP_PROTOCOL_PREFIX) || url.startsWith(HTTPS_PROTOCOL_PREFIX) || url.startsWith("#") || url.startsWith("mailto:"));
    }

    @VisibleForTesting
    String resolveUrl(String baseUrl, String relativeUrl) {
        try {
            URI base = new URI(baseUrl);
            // Encode invalid characters in relative URL before resolving
            String encodedRelativeUrl = UrlUtils.normalizeUrl(relativeUrl);
            URI resolved = base.resolve(encodedRelativeUrl);
            return resolved.toString();
        } catch (URISyntaxException e) {
            return relativeUrl;
        }
    }

    @VisibleForTesting
    String getBaseUrl() {
        String polarionBaseUrl = System.getProperty(PolarionProperties.BASE_URL, LOCALHOST);
        if (!polarionBaseUrl.contains(LOCALHOST)) {
            return enrichByProtocolPrefix(polarionBaseUrl);
        }
        String hostname = Configuration.getInstance().cluster().nodeHostname();
        return enrichByProtocolPrefix(hostname);
    }

    @VisibleForTesting
    String enrichByProtocolPrefix(String hostname) {
        if (com.polarion.core.util.StringUtils.isEmpty(hostname) || hostname.startsWith(HTTP_PROTOCOL_PREFIX) || hostname.startsWith(HTTPS_PROTOCOL_PREFIX)) {
            return hostname;
        } else {
            return HTTP_PROTOCOL_PREFIX + hostname;
        }
    }

    private String getCssValue(@NotNull Element element, @NotNull String cssProperty) {
        CSSDeclarationList cssStyles = getCssStyles(element);
        return CssUtils.getPropertyValue(cssStyles, cssProperty);
    }

    private CSSDeclarationList getCssStyles(@NotNull Element element) {
        String style = "";
        if (element.hasAttr(HtmlTagAttr.STYLE)) {
            style = element.attr(HtmlTagAttr.STYLE);
        }
        return parseCss(style);
    }

    private CSSDeclarationList parseCss(@NotNull String styleAttributeValue) {
        return Optional.ofNullable(CSSReaderDeclarationList.readFromString(styleAttributeValue)).orElse(new CSSDeclarationList());
    }

    private record FontAwesomeSvg(@NotNull String content, double aspectRatio) {
    }

    /**
     * Internal record to hold chapter information during processing.
     */
    private record ChapterInfo(@NotNull Element heading, boolean shouldKeep) {
    }

    private record LinkedWorkitemNodes(@NotNull String role, @NotNull Element roleElement, @NotNull TextNode colonNode,
                                       @Nullable Element suspectElement, @NotNull Element linkedWorkItemElement,
                                       @Nullable TextNode revisionNode, @Nullable Element brElement) {
        Element getNextSibling() {
            return brElement != null ? brElement.nextElementSibling() : linkedWorkItemElement.nextElementSibling();
        }

        void removeAll() {
            roleElement.remove();
            colonNode.remove();
            if (suspectElement != null) {
                suspectElement.remove();
            }
            linkedWorkItemElement.remove();
            if (revisionNode != null) {
                revisionNode.remove();
            }
            if (brElement != null) {
                brElement.remove();
            }
        }

        void removeBr() {
            if (brElement != null) {
                brElement.remove();
            }
        }

        void appendComma() {
            if (revisionNode != null) {
                // The revision is followed by the line break of the markup, which would end up before the comma
                revisionNode.text(revisionNode.text().stripTrailing());
                revisionNode.after(",");
            } else {
                linkedWorkItemElement.after(",");
            }
        }

    }

    @VisibleForTesting
    static @NotNull String replacePolarionTocAnchor(@NotNull String html) {
        return html.replaceAll("<p>\\s*<a name=\"polarion-toc\">\\s*</a>\\s*</p>", "<pd4ml:toc numlen=\"4\"><br/>");
    }
}
