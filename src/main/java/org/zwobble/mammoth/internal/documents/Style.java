package org.zwobble.mammoth.internal.documents;

import java.util.Optional;

public class Style {
    private final String styleId;
    private final Optional<String> name;

    public Style(String styleId, Optional<String> name) {
        this.styleId = styleId;
        this.name = name;
    }

    public String getStyleId() {
        return styleId;
    }

    public Optional<String> getName() {
        return name;
    }

    public String describe() {
        // Modified by Proton AG: the ID and name are cut to their first characters, so describing a
        // style for each paragraph or run that uses it, as warnings do, does not cost its length each time.
        String styleIdDescription = "Style ID: " + shorten(styleId);
        return this.name.map(name -> shorten(name) + " (" + styleIdDescription + ")").orElse(styleIdDescription);
    }

    // Modified by Proton AG: at most the first DESCRIBED_LENGTH characters of value.
    private static String shorten(String value) {
        return value.length() > DESCRIBED_LENGTH ? value.substring(0, DESCRIBED_LENGTH) : value;
    }

    // Modified by Proton AG.
    private static final int DESCRIBED_LENGTH = 100;
}
