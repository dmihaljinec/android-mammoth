# Added by Proton AG: rules R8 applies to apps that depend on this jar.
# mammoth uses javax.xml.stream (StAX), which Android lacks, only to write a style map into a
# document (EmbeddedStyleMap.embedStyleMap); converting documents never needs it.
-dontwarn javax.xml.stream.**
