package org.zwobble.mammoth.internal.xml.parsing;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.ContentHandler;
import org.xml.sax.DTDHandler;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.Parser;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.SAXNotSupportedException;
import org.xml.sax.XMLReader;
import org.zwobble.mammoth.DocumentConverter;
import org.zwobble.mammoth.internal.util.PassThroughException;
import org.zwobble.mammoth.internal.xml.NamespacePrefixes;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.zwobble.mammoth.internal.util.Lists.list;

/**
 * Added by Proton AG: DTDs are rejected with the JDK's parser, which recognises the Xerces-only
 * {@code disallow-doctype-decl}, and with a parser that, like Android's, recognises neither it nor
 * secure processing; and a parsed stream never gives the parser the start of a DTD.
 */
public class SimpleSaxDoctypeTests {
    private static final String FACTORY_PROPERTY = "javax.xml.parsers.SAXParserFactory";
    private static final String SAX_FEATURES = "http://xml.org/sax/features/";
    private static final String LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler";
    private static final String SECRET = "external file content";
    private static final String PART = "<a><b>text</b></a>";
    private static final int BUFFER_SIZE = 64;

    @TempDir
    Path temporaryFolder;

    private final XmlParser parser = new XmlParser(NamespacePrefixes.builder().build());

    @AfterEach
    public void tearDown() {
        System.clearProperty(FACTORY_PROPERTY);
        AndroidLikeSaxParserFactory.refuseLexicalHandler = false;
        AndroidLikeSaxParserFactory.lexicalHandlerSet = false;
    }

    @Test
    public void theJdkParserParsesAPart() {
        assertEquals("text", parser.parseString(PART).innerText());
    }

    @Test
    public void theJdkParserRejectsADoctype() throws IOException {
        for (Map.Entry<String, String> doctype : doctypes().entrySet()) {
            assertRejected(doctype.getKey(), doctype.getValue());
        }
    }

    @Test
    public void aParserWithoutDisallowDoctypeDeclParsesAPart() {
        useAndroidLikeParser();

        assertEquals("text", parser.parseString(PART).innerText());
        assertTrue(AndroidLikeSaxParserFactory.lexicalHandlerSet);
    }

    @Test
    public void aParserWithoutDisallowDoctypeDeclKeepsTheTextOfAPartWithEntitiesAndCdata() {
        useAndroidLikeParser();

        assertEquals("x & y <z>", parser.parseString("<a>x &amp; y <![CDATA[<z>]]><!-- comment --></a>").innerText());
    }

    @Test
    public void aParserWithoutDisallowDoctypeDeclRejectsADoctype() throws IOException {
        useAndroidLikeParser();

        for (Map.Entry<String, String> doctype : doctypes().entrySet()) {
            assertRejected(doctype.getKey(), doctype.getValue());
        }
    }

    @Test
    public void aDocumentConvertsWithEitherParser() throws IOException {
        File document = docx("<w:p><w:r><w:t>Hello</w:t></w:r></w:p>", "");

        assertEquals("<p>Hello</p>", new DocumentConverter().convertToHtml(document).getValue());

        useAndroidLikeParser();

        assertEquals("<p>Hello</p>", new DocumentConverter().convertToHtml(document).getValue());
    }

    @Test
    public void aDocumentWithADoctypeFailsToConvertWithEitherParser() throws IOException {
        File document = docx(
            "<w:p><w:r><w:t>&e;</w:t></w:r></w:p>",
            "<!DOCTYPE w:document [<!ENTITY e \"" + SECRET + "\">]>");

        assertThrows(Exception.class, () -> new DocumentConverter().convertToHtml(document));

        useAndroidLikeParser();

        assertThrows(Exception.class, () -> new DocumentConverter().convertToHtml(document));
    }

    @Test
    public void aParserThatCanNeitherDisallowNorReportADoctypeParsesNothing() {
        useAndroidLikeParser();
        AndroidLikeSaxParserFactory.refuseLexicalHandler = true;

        Exception error = assertThrows(Exception.class, () -> parser.parseString(PART));

        assertInstanceOf(SAXNotRecognizedException.class, error.getCause(), error.toString());
    }

    @Test
    public void aStreamWithADtdFailsAtTheReadThatWouldGiveTheParserItsStartInAnyEncoding() {
        String start = "<?xml version=\"1.0\"?><!DOCTYPE";
        for (Charset charset : list(
            StandardCharsets.UTF_8,
            StandardCharsets.UTF_16LE,
            StandardCharsets.UTF_16BE,
            StandardCharsets.UTF_16,
            Charset.forName("UTF-32")
        )) {
            byte[] bytes = (start + " a [<!ENTITY e \"x\">]><a>&e;</a>").getBytes(charset);
            for (int chunkSize : new int[]{bytes.length, 1}) {
                ByteArrayOutputStream read = new ByteArrayOutputStream();
                InputStream stream = new SimpleSax.DoctypeRejectingInputStream(new ChunkedInputStream(bytes, chunkSize));

                assertThrows(IOException.class, () -> readInto(stream, read), charset + ", " + chunkSize);

                int doctypeEnd = start.getBytes(charset).length;
                assertTrue(read.size() < doctypeEnd, charset + ", " + chunkSize + ": the parser got the DTD");
            }
        }
    }

    @Test
    public void aStreamWithoutADtdIsReadUnchanged() throws IOException {
        String xml = "<?xml version=\"1.0\"?><!-- <!DOCTYP --><a b=\"&lt;!DOCTYPE\">&lt;!DOCTYPE <![CDATA[x]]></a>";
        for (Charset charset : list(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE)) {
            byte[] bytes = xml.getBytes(charset);
            InputStream stream = new SimpleSax.DoctypeRejectingInputStream(new ChunkedInputStream(bytes, 3));
            ByteArrayOutputStream read = new ByteArrayOutputStream();

            readInto(stream, read);

            assertArrayEquals(bytes, read.toByteArray(), charset.name());
        }
    }

    @Test
    public void skippedBytesAreCheckedForADtdToo() {
        InputStream stream = new SimpleSax.DoctypeRejectingInputStream(
            new ByteArrayInputStream("<!DOCTYPE a><a/>".getBytes(StandardCharsets.UTF_8)));

        assertThrows(IOException.class, () -> stream.skip(100));
    }

    @Test
    public void aParserWithoutDisallowDoctypeDeclNeverGetsADtdInUtf16() {
        useAndroidLikeParser();
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><!DOCTYPE a [<!ENTITY e \"x\">]><a>&e;</a>";

        PassThroughException error = assertThrows(
            PassThroughException.class,
            () -> parser.parseStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_16))));

        // Rejected by the stream: the parser's lexical handler never saw the DTD.
        assertInstanceOf(IOException.class, error.getCause());
        assertEquals("DOCTYPE is not allowed", error.getCause().getMessage());
    }

    /** Reads {@code stream} to its end into {@code read}, one read at a time, so what was read before a failure is kept. */
    private static void readInto(InputStream stream, ByteArrayOutputStream read) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        while (true) {
            int count = stream.read(buffer);
            if (count < 0) {
                return;
            }
            read.write(buffer, 0, count);
        }
    }

    /** Gives its bytes at most {@code chunkSize} at a time, as a parser reading in chunks gets them. */
    private static class ChunkedInputStream extends ByteArrayInputStream {
        private final int chunkSize;

        ChunkedInputStream(byte[] bytes, int chunkSize) {
            super(bytes);
            this.chunkSize = chunkSize;
        }

        @Override
        public synchronized int read(byte[] buffer, int offset, int length) {
            return super.read(buffer, offset, Math.min(length, chunkSize));
        }
    }

    /** A {@code .docx} file whose main document has {@code body}, with {@code doctype} before its root element. */
    private File docx(String body, String doctype) throws IOException {
        File file = Files.createTempFile(temporaryFolder, "document", ".docx").toFile();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write((
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + doctype +
                    "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                    "<w:body>" + body + "</w:body></w:document>"
            ).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return file;
    }

    private static void useAndroidLikeParser() {
        System.setProperty(FACTORY_PROPERTY, AndroidLikeSaxParserFactory.class.getName());
    }

    private void assertRejected(String name, String xml) {
        Exception error = assertThrows(Exception.class, () -> parser.parseString(xml), name + " was parsed");

        assertFalse(error.toString().contains(SECRET), name + " read the external file");
    }

    private Map<String, String> doctypes() throws IOException {
        Path external = temporaryFolder.resolve("external.txt");
        Files.write(external, SECRET.getBytes(StandardCharsets.UTF_8));
        Map<String, String> doctypes = new LinkedHashMap<>();
        doctypes.put("DOCTYPE", "<!DOCTYPE a><a>text</a>");
        doctypes.put(
            "DOCTYPE with a public id",
            "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Strict//EN\" \"http://example.com/x.dtd\"><a>text</a>");
        doctypes.put("internal subset", "<!DOCTYPE a [<!ELEMENT a (#PCDATA)>]><a>text</a>");
        doctypes.put("internal entity", "<!DOCTYPE a [<!ENTITY e \"text\">]><a>&e;</a>");
        doctypes.put("nested entities", "<!DOCTYPE a [<!ENTITY e \"text\"><!ENTITY f \"&e;&e;&e;&e;\">]><a>&f;</a>");
        doctypes.put("external entity", "<!DOCTYPE a [<!ENTITY e SYSTEM \"" + external.toUri() + "\">]><a>&e;</a>");
        return doctypes;
    }

    /**
     * The JDK's factory, refusing the features Android's factory does not recognise (any name
     * outside {@code http://xml.org/sax/features/}), and, with {@link #refuseLexicalHandler}, the
     * lexical handler.
     */
    public static class AndroidLikeSaxParserFactory extends SAXParserFactory {
        static volatile boolean refuseLexicalHandler = false;
        static volatile boolean lexicalHandlerSet = false;

        // The JDK's own factory, whatever the system property says.
        private final SAXParserFactory delegate = SAXParserFactory.newInstance(
            "com.sun.org.apache.xerces.internal.jaxp.SAXParserFactoryImpl",
            null);

        @Override
        public void setFeature(String name, boolean value)
            throws ParserConfigurationException, SAXNotRecognizedException, SAXNotSupportedException {
            if (!name.startsWith(SAX_FEATURES)) {
                throw new SAXNotRecognizedException(name);
            }
            delegate.setFeature(name, value);
        }

        @Override
        public boolean getFeature(String name)
            throws ParserConfigurationException, SAXNotRecognizedException, SAXNotSupportedException {
            if (!name.startsWith(SAX_FEATURES)) {
                throw new SAXNotRecognizedException(name);
            }
            return delegate.getFeature(name);
        }

        @Override
        public SAXParser newSAXParser() throws ParserConfigurationException, SAXException {
            delegate.setNamespaceAware(isNamespaceAware());
            return new AndroidLikeSaxParser(delegate.newSAXParser());
        }
    }

    private static class AndroidLikeSaxParser extends SAXParser {
        private final SAXParser delegate;

        AndroidLikeSaxParser(SAXParser delegate) {
            this.delegate = delegate;
        }

        @Override
        @SuppressWarnings("deprecation")
        public Parser getParser() throws SAXException {
            return delegate.getParser();
        }

        @Override
        public XMLReader getXMLReader() throws SAXException {
            return new AndroidLikeXmlReader(delegate.getXMLReader());
        }

        @Override
        public boolean isNamespaceAware() {
            return delegate.isNamespaceAware();
        }

        @Override
        public boolean isValidating() {
            return delegate.isValidating();
        }

        @Override
        public void setProperty(String name, Object value) throws SAXNotRecognizedException, SAXNotSupportedException {
            delegate.setProperty(name, value);
        }

        @Override
        public Object getProperty(String name) throws SAXNotRecognizedException, SAXNotSupportedException {
            return delegate.getProperty(name);
        }
    }

    private static class AndroidLikeXmlReader implements XMLReader {
        private final XMLReader delegate;

        AndroidLikeXmlReader(XMLReader delegate) {
            this.delegate = delegate;
        }

        @Override
        public void setProperty(String name, Object value) throws SAXNotRecognizedException, SAXNotSupportedException {
            if (LEXICAL_HANDLER.equals(name)) {
                if (AndroidLikeSaxParserFactory.refuseLexicalHandler) {
                    throw new SAXNotRecognizedException(name);
                }
                AndroidLikeSaxParserFactory.lexicalHandlerSet = true;
            }
            delegate.setProperty(name, value);
        }

        @Override
        public Object getProperty(String name) throws SAXNotRecognizedException, SAXNotSupportedException {
            return delegate.getProperty(name);
        }

        @Override
        public boolean getFeature(String name) throws SAXNotRecognizedException, SAXNotSupportedException {
            return delegate.getFeature(name);
        }

        @Override
        public void setFeature(String name, boolean value) throws SAXNotRecognizedException, SAXNotSupportedException {
            delegate.setFeature(name, value);
        }

        @Override
        public void setEntityResolver(EntityResolver resolver) {
            delegate.setEntityResolver(resolver);
        }

        @Override
        public EntityResolver getEntityResolver() {
            return delegate.getEntityResolver();
        }

        @Override
        public void setDTDHandler(DTDHandler handler) {
            delegate.setDTDHandler(handler);
        }

        @Override
        public DTDHandler getDTDHandler() {
            return delegate.getDTDHandler();
        }

        @Override
        public void setContentHandler(ContentHandler handler) {
            delegate.setContentHandler(handler);
        }

        @Override
        public ContentHandler getContentHandler() {
            return delegate.getContentHandler();
        }

        @Override
        public void setErrorHandler(ErrorHandler handler) {
            delegate.setErrorHandler(handler);
        }

        @Override
        public ErrorHandler getErrorHandler() {
            return delegate.getErrorHandler();
        }

        @Override
        public void parse(InputSource input) throws IOException, SAXException {
            delegate.parse(input);
        }

        @Override
        public void parse(String systemId) throws IOException, SAXException {
            delegate.parse(systemId);
        }
    }
}
