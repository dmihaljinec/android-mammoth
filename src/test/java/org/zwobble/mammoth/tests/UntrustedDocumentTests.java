package org.zwobble.mammoth.tests;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zwobble.mammoth.DocumentConverter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Added by Proton AG: documents built to fail or slow down the conversion.
 */
public class UntrustedDocumentTests {
    private static final double SLOW_SECONDS = 10.0;

    @TempDir
    Path temporaryFolder;

    @Test
    public void aDisabledEmbeddedStyleMapIsNotEvenRead() throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("mammoth/style-map", "not a style map");
        File document = docx("<w:p><w:r><w:t>text</w:t></w:r></w:p>", parts);

        String html = new DocumentConverter().disableEmbeddedStyleMap().convertToHtml(document).getValue();

        assertEquals("<p>text</p>", html);
    }

    @Test
    public void runsAfterManyFieldsLeftOpenAreReadInLinearTime() throws IOException {
        // Scanning the open fields at each run took about 40 seconds.
        String body = "<w:p>" +
            repeat("<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>", 60_000) +
            repeat("<w:r/>", 95_000) +
            "<w:r><w:t>x</w:t></w:r></w:p>";
        File document = docx(body, new LinkedHashMap<>());
        long started = System.nanoTime();

        String html = new DocumentConverter().convertToHtml(document).getValue();

        double seconds = (System.nanoTime() - started) / 1e9;
        assertEquals("<p>x</p>", html);
        assertTrue(seconds < SLOW_SECONDS, seconds + " s");
    }

    /** A {@code .docx} file whose main document has {@code body}, with the other {@code parts} by path. */
    private File docx(String body, Map<String, String> parts) throws IOException {
        File file = Files.createTempFile(temporaryFolder, "document", ".docx").toFile();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            parts.put(
                "word/document.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                    "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                    "<w:body>" + body + "</w:body></w:document>");
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file;
    }

    private static String repeat(String value, int count) {
        StringBuilder repeated = new StringBuilder(value.length() * count);
        for (int index = 0; index < count; index++) {
            repeated.append(value);
        }
        return repeated.toString();
    }
}
