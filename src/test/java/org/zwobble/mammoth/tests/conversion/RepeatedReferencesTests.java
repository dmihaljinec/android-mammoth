package org.zwobble.mammoth.tests.conversion;

import org.junit.jupiter.api.Test;
import org.zwobble.mammoth.internal.conversion.DocumentToHtml;
import org.zwobble.mammoth.internal.conversion.DocumentToHtmlOptions;
import org.zwobble.mammoth.internal.documents.*;
import org.zwobble.mammoth.internal.html.Html;
import org.zwobble.mammoth.internal.html.HtmlNode;
import org.zwobble.mammoth.internal.results.InternalResult;
import org.zwobble.mammoth.internal.styles.HtmlPath;
import org.zwobble.mammoth.internal.styles.StyleMap;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.zwobble.mammoth.internal.util.Lists.list;
import static org.zwobble.mammoth.tests.documents.DocumentElementMakers.*;

/**
 * Added by Proton AG: a note or comment referenced again keeps the number or label of its first
 * reference and is rendered once, and a reference to a comment the document does not have is left
 * out instead of failing the conversion.
 */
public class RepeatedReferencesTests {
    private static final StyleMap COMMENTS_SHOWN = StyleMap.builder().commentReference(HtmlPath.element("sup")).build();

    @Test
    public void aNoteReferencedAgainKeepsItsNumberAndIsRenderedOnce() {
        Document document = document(
            withChildren(paragraph(withChildren(
                runWithText("One"),
                run(withChildren(new NoteReference(NoteType.FOOTNOTE, "4"))),
                runWithText(" two"),
                run(withChildren(new NoteReference(NoteType.FOOTNOTE, "4"))),
                runWithText(" three"),
                run(withChildren(new NoteReference(NoteType.FOOTNOTE, "7")))))),
            new Notes(list(
                new Note(NoteType.FOOTNOTE, "4", list(paragraphWithText("Four"))),
                new Note(NoteType.FOOTNOTE, "7", list(paragraphWithText("Seven"))))));

        assertEquals(
            "<p>One" + noteReference(4, 1) + " two" + noteReference(4, 1) + " three" + noteReference(7, 2) + "</p>" +
                "<ol>" +
                "<li id=\"doc-42-footnote-4\"><p>Four <a href=\"#doc-42-footnote-ref-4\">↑</a></p></li>" +
                "<li id=\"doc-42-footnote-7\"><p>Seven <a href=\"#doc-42-footnote-ref-7\">↑</a></p></li>" +
                "</ol>",
            convertToHtml(document, StyleMap.EMPTY));
    }

    @Test
    public void notesOfDifferentTypesWithTheSameIdAreDifferentNotes() {
        Document document = document(
            withChildren(paragraph(withChildren(
                run(withChildren(new NoteReference(NoteType.FOOTNOTE, "1"))),
                run(withChildren(new NoteReference(NoteType.ENDNOTE, "1")))))),
            new Notes(list(
                new Note(NoteType.FOOTNOTE, "1", list(paragraphWithText("Foot"))),
                new Note(NoteType.ENDNOTE, "1", list(paragraphWithText("End"))))));

        String html = convertToHtml(document, StyleMap.EMPTY);

        assertEquals(
            "<p>" +
                "<sup><a href=\"#doc-42-footnote-1\" id=\"doc-42-footnote-ref-1\">[1]</a></sup>" +
                "<sup><a href=\"#doc-42-endnote-1\" id=\"doc-42-endnote-ref-1\">[2]</a></sup>" +
                "</p>" +
                "<ol>" +
                "<li id=\"doc-42-footnote-1\"><p>Foot <a href=\"#doc-42-footnote-ref-1\">↑</a></p></li>" +
                "<li id=\"doc-42-endnote-1\"><p>End <a href=\"#doc-42-endnote-ref-1\">↑</a></p></li>" +
                "</ol>",
            html);
    }

    @Test
    public void aCommentReferencedAgainKeepsItsLabelAndIsRenderedOnce() {
        Comment comment = new Comment("4", list(paragraphWithText("Remark")), Optional.empty(), Optional.of("AB"));
        Document document = document(
            withChildren(paragraph(withChildren(
                runWithText("One"),
                run(withChildren(new CommentReference("4"))),
                runWithText(" two"),
                run(withChildren(new CommentReference("4")))))),
            withComments(comment));

        assertEquals(
            "<p>One" + commentReference() + " two" + commentReference() + "</p>" +
                "<dl>" +
                "<dt id=\"doc-42-comment-4\">Comment [AB1]</dt>" +
                "<dd><p>Remark <a href=\"#doc-42-comment-ref-4\">↑</a></p></dd>" +
                "</dl>",
            convertToHtml(document, COMMENTS_SHOWN));
    }

    @Test
    public void aReferenceToACommentTheDocumentDoesNotHaveIsLeftOut() {
        Document document = document(withChildren(paragraph(withChildren(
            runWithText("Hello"),
            run(withChildren(new CommentReference("7")))))));

        assertEquals("<p>Hello</p>", convertToHtml(document, COMMENTS_SHOWN));
    }

    private static String noteReference(int id, int number) {
        return "<sup><a href=\"#doc-42-footnote-" + id + "\" id=\"doc-42-footnote-ref-" + id + "\">[" + number + "]</a></sup>";
    }

    private static String commentReference() {
        return "<sup><a href=\"#doc-42-comment-4\" id=\"doc-42-comment-ref-4\">[AB1]</a></sup>";
    }

    private static String convertToHtml(Document document, StyleMap styleMap) {
        DocumentToHtmlOptions options = DocumentToHtmlOptions.DEFAULT
            .idPrefix("doc-42-")
            .addStyleMap(styleMap);
        InternalResult<List<HtmlNode>> result = DocumentToHtml.convertToHtml(document, options);
        assertFalse(result.getWarnings().iterator().hasNext(), "warnings");
        return Html.write(Html.collapse(Html.stripEmpty(result.getValue())));
    }
}
