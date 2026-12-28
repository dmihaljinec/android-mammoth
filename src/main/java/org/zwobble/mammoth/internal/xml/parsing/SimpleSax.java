package org.zwobble.mammoth.internal.xml.parsing;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.SAXNotSupportedException;
import org.xml.sax.XMLReader;
import org.xml.sax.ext.LexicalHandler;
import org.xml.sax.helpers.DefaultHandler;
import org.zwobble.mammoth.ConversionLimits;
import org.zwobble.mammoth.internal.util.PassThroughException;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

class SimpleSax {
    // Modified by Proton AG: the features and the property below are named, so each can be set on its own.
    private static final String DISALLOW_DOCTYPE_DECL = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final String LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler";

    static void parseStream(InputStream input, SimpleSaxHandler handler) {
        // Modified by Proton AG: the parser never gets the bytes of a DTD.
        parseInputSource(new InputSource(new DoctypeRejectingInputStream(input)), handler);
    }

    static void parseString(String value, SimpleSaxHandler handler) {
        parseInputSource(new InputSource(new StringReader(value)), handler);
    }

    private static void parseInputSource(InputSource inputSource, SimpleSaxHandler handler) {
        SAXParserFactory parserFactory = SAXParserFactory.newInstance();
        parserFactory.setNamespaceAware(true);
        try {
            parserFactory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            // Modified by Proton AG: Android's parser recognises neither the Xerces-only
            // disallow-doctype-decl nor secure processing, and setting them threw, so every
            // conversion failed (https://github.com/mwilliamson/java-mammoth/issues/42). Without
            // disallow-doctype-decl, DTDs are rejected by a lexical handler instead; without a DTD no
            // entity can be declared, which is what secure processing would limit.
            boolean isDoctypeDisallowed = trySetFeature(parserFactory, DISALLOW_DOCTYPE_DECL);
            trySetFeature(parserFactory, XMLConstants.FEATURE_SECURE_PROCESSING);
            SAXParser saxParser = parserFactory.newSAXParser();
            XMLReader xmlReader = saxParser.getXMLReader();
            if (!isDoctypeDisallowed) {
                // Modified by Proton AG: throws when the parser cannot report DTDs, so nothing is
                // parsed without rejecting them.
                xmlReader.setProperty(LEXICAL_HANDLER, new DoctypeRejectingLexicalHandler());
            }
            // Modified by Proton AG: what the parser reports counts against the limits of the conversion
            // running on this thread (ConversionLimits), before any of it is kept.
            ConversionLimits.Part limits = ConversionLimits.startPart();
            xmlReader.setContentHandler(new DefaultHandler() {
                // Modified by Proton AG: counted.
                @Override
                public void startPrefixMapping(String prefix, String uri) {
                    limits.namespace(prefix, uri);
                }

                @Override
                public void startElement(String uri, String localName, String qName, Attributes attributes) throws SAXException {
                    // Modified by Proton AG: counted with its attributes, each counted before the next
                    // one's names are read.
                    limits.element(uri, localName, qName, attributes.getLength());
                    ElementName name = new ElementName(uri, localName);
                    Map<ElementName, String> attributesMap = new HashMap<>();
                    for (int index = 0; index < attributes.getLength(); index++) {
                        String attributeUri = attributes.getURI(index);
                        String attributeLocalName = attributes.getLocalName(index);
                        String value = attributes.getValue(index);
                        limits.attribute(attributeUri, attributeLocalName, value);
                        attributesMap.put(new ElementName(attributeUri, attributeLocalName), value);
                    }
                    handler.startElement(name, attributesMap);
                }

                @Override
                public void endElement(String uri, String localName, String qName) throws SAXException {
                    handler.endElement();
                }

                @Override
                public void characters(char[] ch, int start, int length) throws SAXException {
                    // Modified by Proton AG: counted.
                    limits.text(length);
                    handler.characters(new String(ch, start, length));
                }

                // Modified by Proton AG: counted.
                @Override
                public void processingInstruction(String target, String data) {
                    limits.processingInstruction(target);
                }
            });
            xmlReader.parse(inputSource);
        } catch (IOException exception) {
            throw new PassThroughException(exception);
        } catch (ParserConfigurationException | SAXException exception) {
            throw new RuntimeException(exception);
        }
    }

    // Modified by Proton AG: sets a feature to true, and tells whether the parser took it.
    private static boolean trySetFeature(SAXParserFactory parserFactory, String name) {
        try {
            parserFactory.setFeature(name, true);
            return true;
        } catch (SAXNotRecognizedException | SAXNotSupportedException | ParserConfigurationException exception) {
            return false;
        }
    }

    // Modified by Proton AG: fails the read that would give the parser the start of a DTD, `<!DOCTYPE`,
    // so the parser never reads one. The lexical handler alone stops the parse only after the parser
    // has taken the bytes it was given, and Android's parser keeps reading them after a handler
    // throws. Zero bytes are skipped, so the start of a DTD in UTF-16 or UTF-32 is found as well.
    static class DoctypeRejectingInputStream extends FilterInputStream {
        private static final byte[] DOCTYPE = "<!DOCTYPE".getBytes(StandardCharsets.US_ASCII);
        private static final int SKIP_BUFFER_SIZE = 8 * 1024;
        private int matched = 0;

        DoctypeRejectingInputStream(InputStream input) {
            super(input);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                scan(value);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int count = super.read(buffer, offset, length);
            for (int index = offset; index < offset + count; index++) {
                scan(buffer[index] & 0xFF);
            }
            return count;
        }

        @Override
        public long skip(long count) throws IOException {
            // Skipped bytes are scanned too.
            byte[] buffer = new byte[(int) Math.min(count, SKIP_BUFFER_SIZE)];
            long skipped = 0;
            while (skipped < count) {
                int read = read(buffer, 0, (int) Math.min(count - skipped, buffer.length));
                if (read < 0) {
                    break;
                }
                skipped += read;
            }
            return skipped;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        private void scan(int value) throws IOException {
            if (value == 0) {
                return;
            }
            if (value == DOCTYPE[matched]) {
                matched++;
            } else {
                matched = value == DOCTYPE[0] ? 1 : 0;
            }
            if (matched == DOCTYPE.length) {
                throw new IOException("DOCTYPE is not allowed");
            }
        }
    }

    // Modified by Proton AG: stops the parse at the start of a DTD, before any of its declarations is read.
    private static class DoctypeRejectingLexicalHandler implements LexicalHandler {
        @Override
        public void startDTD(String name, String publicId, String systemId) throws SAXException {
            throw new SAXException("DOCTYPE is not allowed");
        }

        @Override
        public void endDTD() {
        }

        @Override
        public void startEntity(String name) {
        }

        @Override
        public void endEntity(String name) {
        }

        @Override
        public void startCDATA() {
        }

        @Override
        public void endCDATA() {
        }

        @Override
        public void comment(char[] ch, int start, int length) {
        }
    }
}
