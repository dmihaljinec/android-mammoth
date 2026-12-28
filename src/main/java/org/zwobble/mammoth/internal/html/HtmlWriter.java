package org.zwobble.mammoth.internal.html;

import org.zwobble.mammoth.ConversionLimits;

import java.util.Map;

import static org.zwobble.mammoth.internal.util.Lists.orderedBy;

public class HtmlWriter {
    public static void write(HtmlNode node, StringBuilder builder) {
        node.accept(new HtmlNode.Visitor() {
            @Override
            public void visit(HtmlElement element) {
                // Modified by Proton AG: the HTML written is checked against the limit of the conversion
                // running on this thread (ConversionLimits), before each tag, attribute and text is
                // added and after each element.
                ConversionLimits.checkHtmlLength((long) builder.length() + element.getTagName().length() + 1);
                builder.append("<").append(element.getTagName());

                HtmlWriter.generateAttributes(element.getAttributes(), builder);

                if (element.isVoid()) {
                    builder.append(" />");
                } else {
                    builder.append(">");

                    element.getChildren().forEach(child -> write(child, builder));

                    builder
                        .append("</")
                        .append(element.getTagName())
                        .append(">");
                }
                // Modified by Proton AG: checked.
                ConversionLimits.checkHtmlLength(builder.length());
            }

            @Override
            public void visit(HtmlTextNode node) {
                // Modified by Proton AG: checked, before the text is escaped.
                ConversionLimits.checkHtmlLength(builder.length() + escapedLength(node.getValue(), false));
                builder.append(HtmlWriter.escapeText(node.getValue()));
            }

            @Override
            public void visit(HtmlForceWrite forceWrite) {
            }
        });
    }

    private static void generateAttributes(Map<String, String> attributes, StringBuilder builder) {
        for (Map.Entry<String, String> attribute : orderedBy(attributes.entrySet(), Map.Entry::getKey)) {
            // Modified by Proton AG: checked, before the value is escaped.
            ConversionLimits.checkHtmlLength(
                builder.length() + attribute.getKey().length() + escapedLength(attribute.getValue(), true) + 4
            );
            builder
                .append(" ")
                .append(attribute.getKey())
                .append("=\"")
                .append(HtmlWriter.escapeAttributeValue(attribute.getValue()))
                .append("\"");
        }
    }

    // Modified by Proton AG: the length of value once escaped as text, or as an attribute value,
    // computed without escaping it, so a value is checked before it grows up to six times.
    private static long escapedLength(String value, boolean isAttributeValue) {
        long length = value.length();
        for (int index = 0; index < value.length(); index++) {
            switch (value.charAt(index)) {
                case '&':
                    length += "&amp;".length() - 1;
                    break;
                case '<':
                case '>':
                    length += "&lt;".length() - 1;
                    break;
                case '"':
                    if (isAttributeValue) {
                        length += "&quot;".length() - 1;
                    }
                    break;
                default:
                    break;
            }
        }
        return length;
    }

    private static String escapeText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String escapeAttributeValue(String value) {
        return escapeText(value).replace("\"", "&quot;");
    }
}
