package org.zwobble.mammoth;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Added by Proton AG (not part of java-mammoth): limits what a conversion running on this thread
 * ({@link #within}) reads and writes, counted while it runs, so a document makes it keep neither
 * unbounded memory nor more JNI references than the VM allows, in whatever encoding its parts are
 * written.
 *
 * <ul>
 *     <li>Elements, counted across every part the conversion reads, each item at about what it costs
 *     in memory compared with an element: an element counts as one, an attribute, a namespace
 *     declaration or a piece of text the parser reports as a quarter, and each character of the local
 *     name of an element or attribute, of an attribute value, of a namespace declaration or of a
 *     piece of text as 1/64. A string mammoth copies or scans for each use counts its characters
 *     again at each use: a namespace URI it has no prefix for, with each element or attribute named
 *     with it, a relationship target or a content type, each time a reference looks it up, the
 *     instruction of a field, each time it is parsed, and the location of a hyperlink field, for each
 *     run it links.</li>
 *     <li>Names: the distinct names of each part (namespace URIs and prefixes, local and qualified
 *     names of elements and attributes, processing instruction targets), added up over the parts of
 *     the conversion. Android's parser keeps a JNI global reference to each distinct name of a part
 *     until the garbage collector finalizes the parser, after the parse, and the VM aborts the
 *     process when it holds more than 51,200 of them.</li>
 *     <li>HTML: the length of the HTML written.</li>
 * </ul>
 *
 * The conversion stops at the first count over a limit and fails with {@link ExceededException}.
 * It must run on the calling thread, as mammoth's does.
 */
public final class ConversionLimits {
    private static final long UNITS_PER_ELEMENT = 64;
    private static final long UNITS_PER_NODE = 16;
    private static final ThreadLocal<ConversionLimits> CURRENT = new ThreadLocal<>();

    private final long maxUnits;
    private final long maxNames;
    private final long maxHtmlLength;
    private long units = 0;
    private long names = 0;
    private Limit exceeded = null;

    private ConversionLimits(long maxElements, long maxNames, long maxHtmlLength) {
        if (maxElements < 0 || maxNames < 0 || maxHtmlLength < 0) {
            throw new IllegalArgumentException("limits must not be negative");
        }
        this.maxUnits = Math.multiplyExact(maxElements, UNITS_PER_ELEMENT);
        this.maxNames = maxNames;
        this.maxHtmlLength = maxHtmlLength;
    }

    /**
     * Runs {@code conversion} with at most {@code maxElements} elements, counted as described above,
     * at most {@code maxNames} distinct names in its parts together, each part's counted on its own,
     * and at most {@code maxHtmlLength} characters of HTML written.
     *
     * @throws ExceededException when a limit is exceeded, whatever the conversion made of the failure
     *     it caused.
     */
    public static <T> T within(
        long maxElements,
        long maxNames,
        long maxHtmlLength,
        Conversion<T> conversion
    ) throws IOException {
        ConversionLimits limits = new ConversionLimits(maxElements, maxNames, maxHtmlLength);
        ConversionLimits previous = CURRENT.get();
        CURRENT.set(limits);
        T result;
        try {
            result = conversion.run();
        } catch (IOException | RuntimeException exception) {
            limits.throwIfExceeded();
            throw exception;
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
        limits.throwIfExceeded();
        return result;
    }

    /** Starts counting a part the parser is about to read, against the limits of the conversion running on this thread, if any. */
    public static Part startPart() {
        ConversionLimits limits = CURRENT.get();
        return limits == null ? Part.UNLIMITED : new Part(limits);
    }

    /** Counts the characters of {@code value}, which the conversion copies or scans for one use. */
    public static void countUse(CharSequence value) {
        ConversionLimits limits = CURRENT.get();
        if (limits != null && value != null) {
            limits.count(value.length());
        }
    }

    /** Checks the {@code length} the HTML written will have against the HTML limit. */
    public static void checkHtmlLength(long length) {
        ConversionLimits limits = CURRENT.get();
        if (limits != null) {
            limits.throwIfExceeded();
            if (length > limits.maxHtmlLength) {
                limits.exceed(Limit.HTML);
            }
        }
    }

    private void count(long units) {
        throwIfExceeded();
        this.units += units;
        if (this.units > maxUnits) {
            exceed(Limit.ELEMENTS);
        }
    }

    private void countName() {
        throwIfExceeded();
        names++;
        if (names > maxNames) {
            exceed(Limit.NAMES);
        }
    }

    private void exceed(Limit limit) {
        exceeded = limit;
        throw new ExceededException(limit);
    }

    private void throwIfExceeded() {
        if (exceeded != null) {
            throw new ExceededException(exceeded);
        }
    }

    /** What the parser reports in one part. Each method throws {@link ExceededException} when a limit is exceeded. */
    public static final class Part {
        private static final Part UNLIMITED = new Part(null);

        private final ConversionLimits limits;
        private final Set<String> names = new HashSet<>();

        private Part(ConversionLimits limits) {
            this.limits = limits;
        }

        /** An element with its names and the number of its attributes, which come with {@link #attribute}. */
        public void element(String uri, String localName, String qName, int attributes) {
            count(UNITS_PER_ELEMENT + UNITS_PER_NODE * attributes + length(localName));
            name(uri);
            name(localName);
            name(qName);
        }

        /** An attribute, given before the parser is asked for the next attribute's names. */
        public void attribute(String uri, String localName, String value) {
            count(length(localName) + length(value));
            name(uri);
            name(localName);
        }

        public void namespace(String prefix, String uri) {
            count(UNITS_PER_NODE + length(prefix) + length(uri));
            name(prefix);
            name(uri);
        }

        public void text(int length) {
            count(UNITS_PER_NODE + length);
        }

        public void processingInstruction(String target) {
            name(target);
        }

        private void count(long units) {
            if (limits != null) {
                limits.count(units);
            }
        }

        private void name(String name) {
            if (limits == null || name == null) {
                return;
            }
            limits.throwIfExceeded();
            if (names.add(name)) {
                limits.countName();
            }
        }

        private static long length(String value) {
            return value == null ? 0 : value.length();
        }
    }

    /** A conversion run with limits. */
    @FunctionalInterface
    public interface Conversion<T> {
        T run() throws IOException;
    }

    public enum Limit {
        ELEMENTS,
        NAMES,
        HTML
    }

    /** A limit was exceeded. The message names the limit only. */
    public static final class ExceededException extends RuntimeException {
        private final Limit limit;

        ExceededException(Limit limit) {
            super("Conversion limit exceeded: " + limit);
            this.limit = limit;
        }

        public Limit getLimit() {
            return limit;
        }
    }
}
